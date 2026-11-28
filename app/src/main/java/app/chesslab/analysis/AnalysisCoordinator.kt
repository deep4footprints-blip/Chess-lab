package app.chesslab.analysis

import android.content.Context
import app.chesslab.chess.ChessSupport
import app.chesslab.chess.Terminal
import app.chesslab.data.AnalysisRunEntity
import app.chesslab.data.CandidateLineEntity
import app.chesslab.data.ChessLabDb
import app.chesslab.data.DerivedMetricsEntity
import app.chesslab.data.EnginePolicy
import app.chesslab.data.EngineSettings
import app.chesslab.data.GameEntity
import app.chesslab.data.GameRepository
import app.chesslab.data.MoveMetricsEntity
import app.chesslab.data.PositionEntity
import app.chesslab.data.SettingsStore
import app.chesslab.data.toDomain
import app.chesslab.data.toEntity
import app.chesslab.domain.Candidate
import app.chesslab.domain.ClockUtil
import app.chesslab.domain.Color
import app.chesslab.domain.GamePhase
import app.chesslab.domain.Metrics
import app.chesslab.domain.MetricConfig
import app.chesslab.domain.MoveAnalyzer
import app.chesslab.domain.MoveLabel
import app.chesslab.domain.PlyInput
import app.chesslab.domain.PositionAnalysis
import app.chesslab.domain.Score
import app.chesslab.domain.ScoreKind
import app.chesslab.domain.Wdl
import app.chesslab.engine.EngineException
import app.chesslab.engine.EngineManager
import app.chesslab.engine.SearchLimit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

data class AnalysisProgress(val gameId: String, val done: Int, val total: Int, val stage: String)

/** A live (not persisted into metrics) analysis of a single position for the Analysis screen. */
data class LiveAnalysis(
    val fen: String,
    val candidates: List<Candidate>,
    val sanLines: List<List<String>>,
    val depth: Int,
    val nps: Long,
    val engineVersion: String,
    val budgetKey: String,
)

class AnalysisCoordinator(
    private val context: Context,
    private val db: ChessLabDb,
    private val engine: EngineManager,
    private val settings: SettingsStore,
    private val repo: GameRepository,
    val config: MetricConfig = MetricConfig(),
) {
    private val _progress = MutableStateFlow<AnalysisProgress?>(null)
    val progress: StateFlow<AnalysisProgress?> = _progress

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError

    /**
     * Analyses every position of a game (resumable: positions that already have a completed run
     * for the same budget are skipped), then derives and stores metrics, then re-checks apparent
     * mistakes/blunders at a deeper search (spec §6).
     */
    suspend fun analyzeGame(gameId: String) {
        val game = db.games().get(gameId) ?: return
        val s = settings.engine.value
        val mainKey = s.budgetKey()
        db.games().setAnalysis(gameId, "RUNNING", mainKey, null, null)
        _lastError.value = null
        try {
            val positions = repo.ensurePositions(game)
            val status = engine.validate()
            val info = (status as? app.chesslab.engine.EngineStatus.Ready)?.info
                ?: throw EngineException("NOT_READY", (status as? app.chesslab.engine.EngineStatus.Failed)?.message ?: "Engine not ready")

            val total = positions.size
            val alreadyDone = db.analysis().completedRunsForGame(gameId)
                .filter { it.budgetKey == mainKey && it.engineVersion == info.version }
                .map { it.positionId }.toSet()
            engine.withEngine(s) { e -> e.newGame() }
            var done = positions.count { it.positionId in alreadyDone }
            _progress.value = AnalysisProgress(gameId, done, total, "Analysing positions")

            for (p in positions) {
                coroutineContext.ensureActive()
                if (p.positionId in alreadyDone) continue
                coolDownIfNeeded(gameId, done, total)
                analyzeAndStore(p, s, s.depth, s.movetimeMs, "main", info.name, info.version, info.sha256)
                done++
                _progress.value = AnalysisProgress(gameId, done, total, "Analysing positions")
                if (done % 10 == 0) recomputeMetrics(game, positions) // keep UI useful during long jobs
            }

            _progress.value = AnalysisProgress(gameId, done, total, "Computing metrics")
            recomputeMetrics(game, positions)

            if (s.recheck) recheck(game, positions, s, info.name, info.version, info.sha256)

            db.games().setAnalysis(gameId, "DONE", mainKey, System.currentTimeMillis(), null)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { db.games().setAnalysis(gameId, "CANCELLED", mainKey, null, null) }
            throw e
        } catch (e: EngineException) {
            _lastError.value = e.message
            db.games().setAnalysis(gameId, "FAILED", mainKey, null, e.message)
        } catch (e: Exception) {
            val msg = e.message ?: e.javaClass.simpleName
            _lastError.value = msg
            db.games().setAnalysis(gameId, "FAILED", mainKey, null, msg)
        } finally {
            _progress.value = null
        }
    }

    private suspend fun coolDownIfNeeded(gameId: String, done: Int, total: Int) {
        while (EnginePolicy.isCritical(context)) {
            _progress.value = AnalysisProgress(gameId, done, total, "Device is hot – cooling down")
            delay(15_000)
            coroutineContext.ensureActive()
        }
    }

    private suspend fun analyzeAndStore(
        p: PositionEntity, s: EngineSettings, depth: Int, movetimeMs: Long, purpose: String,
        engineName: String, engineVersion: String, hash: String?,
    ) {
        val started = System.currentTimeMillis()
        val side = Color.valueOf(p.sideToMove)
        val terminal = ChessSupport.terminal(p.fen)
        if (terminal != Terminal.NONE) {
            storeTerminal(p, terminal, side, engineName, engineVersion)
            return
        }
        val result = engine.withEngine(s) { e -> e.analyze(p.fen, side, SearchLimit(depth = depth, movetimeMs = movetimeMs), s.multiPv, timeoutMs = movetimeMs + 30_000L) }
        val runId = db.analysis().insertRun(
            AnalysisRunEntity(
                positionId = p.positionId, engineName = engineName, engineVersion = engineVersion, binaryHash = hash,
                optionsJson = engine.optionsJson(s), depthLimit = depth, nodesLimit = null, movetimeMs = movetimeMs,
                multiPv = s.multiPv, startedAtUtc = started, completedAtUtc = System.currentTimeMillis(),
                status = "COMPLETED", error = null, budgetKey = s.budgetKey(depth, movetimeMs), purpose = purpose,
            ),
        )
        db.analysis().insertCandidates(result.candidates.map { c ->
            val san = ChessSupport.uciLineToSan(p.fen, c.pv)
            c.toEntity(runId, san.firstOrNull(), san)
        })
    }

    /** Positions with no legal moves are scored from the rules, not by the engine. */
    private suspend fun storeTerminal(p: PositionEntity, t: Terminal, side: Color, engineName: String, engineVersion: String) {
        val now = System.currentTimeMillis()
        val runId = db.analysis().insertRun(
            AnalysisRunEntity(
                positionId = p.positionId, engineName = engineName, engineVersion = engineVersion, binaryHash = null,
                optionsJson = "{}", depthLimit = null, nodesLimit = null, movetimeMs = null, multiPv = 1,
                startedAtUtc = now, completedAtUtc = now, status = "COMPLETED", error = null,
                budgetKey = "terminal", purpose = "terminal",
            ),
        )
        // The side to move has no moves: checkmate means that side lost; stalemate is a draw.
        val (score, wdl) = when (t) {
            Terminal.CHECKMATE -> Score(ScoreKind.MATE, 0) to (if (side == Color.WHITE) Wdl(0, 0, 1000) else Wdl(1000, 0, 0))
            else -> Score(ScoreKind.CP, 0) to Wdl(0, 1000, 0)
        }
        val c = Candidate(1, "(none)", emptyList(), score, wdl, 0, 0, 0, 0)
        db.analysis().insertCandidates(listOf(c.toEntity(runId, null, emptyList())))
    }

    private suspend fun recheck(
        game: GameEntity, positions: List<PositionEntity>, s: EngineSettings,
        engineName: String, engineVersion: String, hash: String?,
    ) {
        val flagged = db.metrics().movesForGame(game.gameId)
            .filter { it.label == MoveLabel.MISTAKE.name || it.label == MoveLabel.BLUNDER.name }
        if (flagged.isEmpty()) return
        val deepDepth = (s.depth + s.recheckExtraDepth).coerceAtMost(30)
        val deepTime = s.movetimeMs * 3
        val deepKey = s.budgetKey(deepDepth, deepTime)
        val alreadyDeep = db.analysis().completedRunsForGame(game.gameId).filter { it.budgetKey == deepKey }.map { it.positionId }.toSet()
        val plies = flagged.flatMap { listOf(it.ply - 1, it.ply) }.distinct().sorted()
        var i = 0
        for (ply in plies) {
            coroutineContext.ensureActive()
            val p = positions[ply]
            _progress.value = AnalysisProgress(game.gameId, i++, plies.size, "Re-checking critical moves deeper")
            if (p.positionId in alreadyDeep) continue
            coolDownIfNeeded(game.gameId, i, plies.size)
            analyzeAndStore(p, s, deepDepth, deepTime, "recheck", engineName, engineVersion, hash)
        }
        recomputeMetrics(game, positions)
    }

    /** Pure recomputation from stored engine output; never touches the engine (spec §13). */
    suspend fun recomputeMetrics(game: GameEntity, positions: List<PositionEntity>) {
        val runs = db.analysis().completedRunsForGame(game.gameId)
        val latest = HashMap<Long, AnalysisRunEntity>()
        for (r in runs) latest[r.positionId] = r // oldest first, so the newest run per position wins
        val recheckedPositions = runs.filter { it.purpose == "recheck" }.map { it.positionId }.toSet()
        val byRun: Map<Long, List<CandidateLineEntity>> = db.analysis().candidatesForGame(game.gameId).groupBy { it.analysisId }

        val analyses: List<PositionAnalysis?> = positions.map { p ->
            val r = latest[p.positionId] ?: return@map null
            val cands = byRun[r.analysisId].orEmpty().sortedBy { it.rank }
            if (cands.isEmpty()) null
            else PositionAnalysis(p.fen, Color.valueOf(p.sideToMove), cands.map { it.toDomain() }, r.budgetKey, r.engineVersion)
        }
        val candEntityByPosition: Map<Long, List<CandidateLineEntity>> =
            latest.mapValues { (_, r) -> byRun[r.analysisId].orEmpty().sortedBy { it.rank } }

        val inputs = positions.drop(1).map { p ->
            val pre = positions[p.ply - 1]
            PlyInput(p.ply, Color.valueOf(pre.sideToMove), p.uci!!, GamePhase.valueOf(pre.phase))
        }
        val metrics = MoveAnalyzer.analyzeGame(inputs, analyses, config)
        val now = System.currentTimeMillis()

        val moveRows = ArrayList<MoveMetricsEntity>()
        for (m in metrics) {
            if (m == null) continue
            val post = positions[m.ply]
            val pre = positions[m.ply - 1]
            val bestSan = candEntityByPosition[pre.positionId]?.firstOrNull { it.rank == 1 }?.firstSan
            moveRows += MoveMetricsEntity(
                gameId = game.gameId, ply = m.ply, playerColor = m.player.name, playedUci = m.playedUci,
                playedSan = post.san.orEmpty(), bestUci = m.bestUci, bestSan = bestSan,
                esBest = m.esBest, esPlayed = m.esPlayed, esSource = m.esSource.name, lossEs = m.lossEs, cpl = m.cpl,
                accuracy = m.accuracy, label = m.label.name, playedRank = m.playedRank,
                sharpnessBefore = m.sharpnessBefore, sharpnessAfter = m.sharpnessAfter, deltaSharpness = m.deltaSharpness,
                topTwoGapBefore = m.topTwoGapBefore, candidateSpreadBefore = m.candidateSpreadBefore,
                phase = m.phase.name, isMateTransition = m.isMateTransition,
                moveTimeCs = ClockUtil.moveTimeCs(post.clockBeforeCs, post.clockAfterCs, game.incrementSec),
                clockRemainingCs = post.clockAfterCs,
                timeTrouble = ClockUtil.isTimeTrouble(post.clockBeforeCs, game.initialSec, config),
                rechecked = pre.positionId in recheckedPositions || post.positionId in recheckedPositions,
                metricVersion = config.version, calculatedAtUtc = now,
            )
        }

        val derived = ArrayList<DerivedMetricsEntity>()
        for ((i, a) in analyses.withIndex()) {
            if (a == null) continue
            val p = positions[i]
            val es = Metrics.candidateEs(a, config)
            val top = a.top
            derived += DerivedMetricsEntity(
                positionId = p.positionId, analysisId = latest.getValue(p.positionId).analysisId, metricVersion = config.version,
                esWhite = top?.let { Metrics.expectedScore(it, Color.WHITE, config).value },
                esSource = Metrics.positionEsSource(a, config).name,
                candidateSpread = Metrics.candidateSpread(es), topTwoGap = Metrics.topTwoGap(es),
                sharpnessA = Metrics.sharpnessA(a, config), sharpnessARange = Metrics.sharpnessARange(a, config),
                entropy = Metrics.candidateEntropy(es, config), calculatedAtUtc = now,
            )
        }
        db.metrics().deleteMovesForGame(game.gameId)
        db.metrics().upsertMoves(moveRows)
        db.metrics().upsertDerived(derived)
    }

    /** Recomputes metrics for a stored game (e.g. after a metric-definition change). */
    suspend fun recompute(gameId: String) {
        val game = db.games().get(gameId) ?: return
        recomputeMetrics(game, repo.ensurePositions(game))
    }

    /**
     * Analyses one position on demand (spec P0 #8). Returns null when the engine is busy with a
     * game analysis. The result is shown live and is not mixed into stored game metrics.
     */
    suspend fun analyzeLive(fen: String): Result<LiveAnalysis?> {
        val s = settings.engine.value
        return try {
            val st = engine.validate()
            val info = (st as? app.chesslab.engine.EngineStatus.Ready)?.info
                ?: return Result.failure(EngineException("NOT_READY", (st as app.chesslab.engine.EngineStatus.Failed).message))
            val side = ChessSupport.sideToMove(fen)
            val r = engine.tryWithEngine(s) { e -> e.analyze(fen, side, SearchLimit(depth = s.depth + 2, movetimeMs = s.movetimeMs * 4), s.multiPv, s.movetimeMs * 4 + 30_000) }
                ?: return Result.success(null)
            Result.success(
                LiveAnalysis(
                    fen, r.candidates, r.candidates.map { ChessSupport.uciLineToSan(fen, it.pv, 12) },
                    r.depth, r.nps, info.name, s.budgetKey(),
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
