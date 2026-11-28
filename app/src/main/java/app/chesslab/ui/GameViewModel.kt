package app.chesslab.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.chesslab.ChessLabApp
import app.chesslab.analysis.AnalysisService
import app.chesslab.analysis.LiveAnalysis
import app.chesslab.data.CandidateLineEntity
import app.chesslab.data.DerivedMetricsEntity
import app.chesslab.data.GameEntity
import app.chesslab.data.MoveMetricsEntity
import app.chesslab.data.PositionEntity
import app.chesslab.domain.Aggregate
import app.chesslab.domain.Color
import app.chesslab.domain.GameRecord
import app.chesslab.domain.MoveAnalyzer
import app.chesslab.domain.Stats
import app.chesslab.data.clocks
import app.chesslab.data.toDomain
import app.chesslab.data.userColorEnum
import app.chesslab.data.userScore
import app.chesslab.export.ExportBuilder
import app.chesslab.export.ExportGame
import app.chesslab.export.Exporters
import app.chesslab.export.Redactor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class GameUi(
    val game: GameEntity,
    val positions: List<PositionEntity>,
    val moveByPly: Map<Int, MoveMetricsEntity>,
    /** Candidate lines of the newest completed run for each ply's position, rank order. */
    val candsByPly: Map<Int, List<CandidateLineEntity>>,
    val derivedByPly: Map<Int, DerivedMetricsEntity>,
    val analysedPositions: Int,
) {
    val plyCount: Int get() = positions.size - 1
    val userMoves: List<MoveMetricsEntity> get() = moveByPly.values.filter { it.playerColor == game.userColor }.sortedBy { it.ply }
}

sealed interface LiveUi {
    data object Idle : LiveUi
    data object Running : LiveUi
    data object Busy : LiveUi
    data class Result(val ply: Int, val analysis: LiveAnalysis) : LiveUi
    data class Error(val message: String) : LiveUi
}

class GameViewModel(app: Application, private val gameId: String) : AndroidViewModel(app) {
    private val c = (app as ChessLabApp).container
    private val cfg = c.coordinator.config

    val ply = MutableStateFlow(0)
    val live = MutableStateFlow<LiveUi>(LiveUi.Idle)
    val loadError = MutableStateFlow<String?>(null)
    val progress = c.coordinator.progress
    val engineStatus = c.engine.status

    /** Master-database info per move ply (only for games from the standard start position). */
    val book = MutableStateFlow<Map<Int, app.chesslab.insight.BookInfo>>(emptyMap())
    val bookNote = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val g = c.db.games().get(gameId) ?: return@launch
            val positions = try { c.repo.ensurePositions(g) } catch (e: Exception) { loadError.value = e.message; return@launch }
            if (g.initialFen == null) {
                val moves = positions.drop(1).mapNotNull { it.uci }
                val r = c.explorer.lookup(g.gameId, moves, c.tokens.token())
                book.value = r.byPly
                bookNote.value = r.note
            }
        }
    }

    val ui: StateFlow<GameUi?> = combine(
        c.db.games().observe(gameId),
        c.db.positions().observeForGame(gameId),
        c.db.analysis().observeCompletedRunsForGame(gameId),
        c.db.analysis().observeCandidatesForGame(gameId),
        c.db.metrics().observeMovesForGame(gameId),
    ) { game, positions, runs, cands, moves ->
        if (game == null || positions.isEmpty()) return@combine null
        val latestRun = HashMap<Long, Long>() // positionId -> newest analysisId
        for (r in runs) latestRun[r.positionId] = r.analysisId
        val byRun = cands.groupBy { it.analysisId }
        val candsByPly = HashMap<Int, List<CandidateLineEntity>>()
        for (p in positions) {
            val id = latestRun[p.positionId] ?: continue
            byRun[id]?.let { candsByPly[p.ply] = it.sortedBy { c -> c.rank } }
        }
        GameUi(game, positions, moves.associateBy { it.ply }, candsByPly, emptyMap(), latestRun.size)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val derived: StateFlow<Map<Int, DerivedMetricsEntity>> = combine(
        c.db.metrics().observeDerivedForGame(gameId), c.db.positions().observeForGame(gameId),
    ) { d, p ->
        val byPos = d.associateBy { it.positionId }
        p.mapNotNull { pos -> byPos[pos.positionId]?.let { pos.ply to it } }.toMap()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    fun select(p: Int, max: Int) { ply.value = p.coerceIn(0, max); if (live.value !is LiveUi.Running) live.value = LiveUi.Idle }

    fun analyzeGame() = AnalysisService.start(getApplication(), listOf(gameId))
    fun analyzeGameNow() = AnalysisService.start(getApplication(), listOf(gameId), exclusive = true)
    fun cancelAnalysis() = AnalysisService.cancel(getApplication())

    fun analyzeCurrentPosition(fen: String, forPly: Int) {
        if (live.value is LiveUi.Running) return
        live.value = LiveUi.Running
        viewModelScope.launch(Dispatchers.IO) {
            val r = c.coordinator.analyzeLive(fen)
            live.value = r.fold(
                onSuccess = { a -> if (a == null) LiveUi.Busy else LiveUi.Result(forPly, a) },
                onFailure = { e -> LiveUi.Error(Redactor.redact(e.message ?: e.javaClass.simpleName)) },
            )
        }
    }

    private fun buildExport(u: GameUi): ExportGame {
        val top = u.candsByPly.mapValues { (_, v) -> v.first() }
        val info = c.engine.info
        return ExportBuilder.build(u.game, u.positions, u.moveByPly, top, info?.name, cfg.version)
    }

    fun exportPgn(u: GameUi): String = Exporters.pgn(buildExport(u))
    fun exportCsv(u: GameUi): String = Exporters.csv(listOf(buildExport(u)))

    fun exportReport(u: GameUi): String {
        val e = buildExport(u)
        val g = u.game
        val mine = u.userMoves.map { it.toDomain() }
        val record = GameRecord(
            g.gameId, g.userColorEnum(), g.userScore() ?: 0.5, g.speed, g.rated, g.eco, g.openingName, g.playedAtUtc, null, mine,
            u.userMoves.filter { it.timeTrouble }.map { it.ply }.toSet(), g.clocks().isNotEmpty(),
        )
        val agg: Aggregate = Stats.aggregate(listOf(record), cfg)
        val critical = MoveAnalyzer.criticalMoments(mine, cfg).mapNotNull { m -> e.plies.firstOrNull { it.ply == m.ply } }
        return Exporters.report(e, agg, critical, cfg)
    }
}
