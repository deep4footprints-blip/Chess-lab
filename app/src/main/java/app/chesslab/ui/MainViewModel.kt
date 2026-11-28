package app.chesslab.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.chesslab.ChessLabApp
import app.chesslab.analysis.AnalysisService
import app.chesslab.data.EngineSettings
import app.chesslab.data.GameEntity
import app.chesslab.data.clocks
import app.chesslab.data.opponentRating
import app.chesslab.data.toDomain
import app.chesslab.data.userColorEnum
import app.chesslab.data.userRating
import app.chesslab.data.userScore
import app.chesslab.domain.Aggregate
import app.chesslab.domain.Color
import app.chesslab.domain.GamePhase
import app.chesslab.domain.GameRecord
import app.chesslab.domain.Stats
import app.chesslab.export.Redactor
import app.chesslab.lichess.GameQuery
import app.chesslab.lichess.LichessException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

sealed interface Route {
    data object Games : Route
    data object Insights : Route
    data object Engine : Route
    data object Settings : Route
    data class Game(val id: String) : Route
    data object Analyze : Route
    data class Report(val id: String, val startPly: Int? = null) : Route
}

sealed interface ImportUi {
    data object Idle : ImportUi
    data class Running(val message: String) : ImportUi
    data class Done(val summary: String) : ImportUi
    data class Failed(val message: String) : ImportUi
}

sealed interface LinkUi {
    data object Idle : LinkUi
    data class Loading(val message: String) : LinkUi
    data class Failed(val message: String) : LinkUi
}

data class TrendPoint(val label: String, val accuracy: Double?, val blunderRate: Double?, val mistakeRate: Double?, val games: Int, val moves: Int)

data class InsightsUi(
    val records: List<GameRecord> = emptyList(),
    val overall: Aggregate? = null,
    val byColor: Map<String, Aggregate> = emptyMap(),
    val bySpeed: Map<String, Aggregate> = emptyMap(),
    val byPhase: Map<GamePhase, Aggregate> = emptyMap(),
    val byOpening: List<Pair<String, Aggregate>> = emptyList(),
    val trend: List<TrendPoint> = emptyList(),
    val eligibleGames: Int = 0,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as ChessLabApp).container
    private val cfg = c.coordinator.config

    val route = MutableStateFlow<Route>(Route.Analyze)
    val linkUi = MutableStateFlow<LinkUi>(LinkUi.Idle)
    val connected = MutableStateFlow(c.repo.isConnected())
    val username = MutableStateFlow(c.repo.username())
    val connectBusy = MutableStateFlow(false)
    val connectError = MutableStateFlow<String?>(null)

    val filters = MutableStateFlow(GameFilters())
    val importUi = MutableStateFlow<ImportUi>(ImportUi.Idle)
    private var importJob: Job? = null

    val engineStatus = c.engine.status
    val engineSettings: StateFlow<EngineSettings> = c.settings.engine
    val analysisProgress = c.coordinator.progress
    val analysisError = c.coordinator.lastError
    val selfTest = MutableStateFlow<List<String>?>(null)
    val selfTestBusy = MutableStateFlow(false)

    val allGames: StateFlow<List<GameEntity>> = c.repo.games.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredGames: StateFlow<List<GameEntity>> = combine(allGames, filters) { g, f ->
        val now = System.currentTimeMillis()
        g.filter { it.matches(f, now) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val insights: StateFlow<InsightsUi> = combine(allGames, c.db.metrics().observeAllMoves(), filters) { games, moves, f ->
        buildInsights(games, moves, f)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), InsightsUi())

    init {
        // Validate the engine once at startup so Engine/Onboarding screens show real status.
        viewModelScope.launch(Dispatchers.IO) { c.engine.validate() }
    }

    /** The bottom-bar tab to return to from a report. */
    val lastTab = MutableStateFlow<Route>(Route.Analyze)

    fun navigate(r: Route) {
        if (r !is Route.Game && r !is Route.Report) lastTab.value = r
        route.value = r
    }
    fun setFilters(f: GameFilters) { filters.value = f }

    fun connect(token: String) {
        if (connectBusy.value) return
        connectBusy.value = true
        connectError.value = null
        viewModelScope.launch {
            try {
                val name = c.repo.connect(token)
                username.value = name
                connected.value = true
            } catch (e: LichessException) {
                connectError.value = Redactor.redact(e.message ?: "Could not connect")
            } catch (e: Exception) {
                connectError.value = Redactor.redact("Could not connect: ${e.javaClass.simpleName}")
            } finally {
                connectBusy.value = false
            }
        }
    }

    fun disconnect() {
        c.repo.disconnect()
        connected.value = false
        username.value = null
    }

    fun importGames(max: Int, sinceDays: Int?) {
        if (importJob?.isActive == true) return
        importUi.value = ImportUi.Running("Connecting to Lichess…")
        importJob = viewModelScope.launch {
            try {
                val since = sinceDays?.let { System.currentTimeMillis() - it * 86_400_000L }
                val r = c.repo.importGames(GameQuery(max = max, sinceMs = since)) { p -> importUi.value = ImportUi.Running(p.message) }
                importUi.value = ImportUi.Done(
                    "${r.newGames} new, ${r.alreadyStored} already stored" +
                        (if (r.unsupported > 0) ", ${r.unsupported} skipped (unsupported variant)" else "") +
                        (if (r.malformed > 0) ", ${r.malformed} malformed records skipped" else ""),
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                importUi.value = ImportUi.Idle
                throw e
            } catch (e: LichessException) {
                importUi.value = ImportUi.Failed(Redactor.redact(e.message ?: "Import failed") + " Games received so far were kept.")
            } catch (e: Exception) {
                importUi.value = ImportUi.Failed(Redactor.redact("Import failed: ${e.javaClass.simpleName}") + " Games received so far were kept.")
            }
        }
    }

    fun cancelImport() { importJob?.cancel() }

    /** "Analyse a game": fetch one game from a link/PGN, start its analysis, open its report. */
    fun analyzeLink(input: String) {
        if (linkUi.value is LinkUi.Loading) return
        val link = app.chesslab.source.GameLinks.parse(input)
        if (link == null) {
            linkUi.value = LinkUi.Failed("Paste a Lichess or Chess.com game link, a Lichess game id, or the game's PGN.")
            return
        }
        linkUi.value = LinkUi.Loading(
            when (link) {
                is app.chesslab.source.GameLink.Lichess -> "Fetching game from Lichess…"
                is app.chesslab.source.GameLink.ChessCom -> "Fetching game from Chess.com…"
                is app.chesslab.source.GameLink.Pgn -> "Reading PGN…"
            },
        )
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val id = c.repo.importLink(link)
                AnalysisService.start(getApplication(), listOf(id), exclusive = true)
                linkUi.value = LinkUi.Idle
                route.value = Route.Report(id, (link as? app.chesslab.source.GameLink.Lichess)?.ply)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                linkUi.value = LinkUi.Failed(Redactor.redact(e.message ?: e.javaClass.simpleName))
            }
        }
    }

    fun openReport(id: String) {
        route.value = Route.Report(id)
    }

    fun analyze(ids: List<String>) {
        if (ids.isEmpty()) return
        AnalysisService.start(getApplication(), ids)
    }

    fun cancelAnalysis() = AnalysisService.cancel(getApplication())

    fun updateEngineSettings(s: EngineSettings) = c.settings.update(s)
    fun resetEngineSettings() = c.settings.resetToRecommended()

    fun runSelfTest() {
        if (selfTestBusy.value) return
        selfTestBusy.value = true
        selfTest.value = listOf("Running self-test…")
        viewModelScope.launch(Dispatchers.IO) {
            val r = c.engine.selfTest(c.settings.engine.value)
            selfTest.value = r.lines
            selfTestBusy.value = false
        }
    }

    fun deleteAllData() {
        viewModelScope.launch(Dispatchers.IO) { c.repo.deleteAllData() }
    }

    fun recomputeAllMetrics() {
        viewModelScope.launch(Dispatchers.IO) {
            allGames.value.filter { it.analysisStatus == "DONE" || it.analysisStatus == "CANCELLED" }.forEach { c.coordinator.recompute(it.gameId) }
        }
    }

    private fun buildInsights(games: List<GameEntity>, moves: List<app.chesslab.data.MoveMetricsEntity>, f: GameFilters): InsightsUi {
        val now = System.currentTimeMillis()
        val movesByGame = moves.groupBy { it.gameId }
        val me = username.value?.lowercase()
        // Games opened from a link may be other people's games: only the user's own games feed Insights.
        val analysed = games.filter {
            it.analysisStatus == "DONE" && it.matches(f, now) && movesByGame.containsKey(it.gameId) &&
                (me == null || it.white.lowercase() == me || it.black.lowercase() == me)
        }
        val records = analysed.mapNotNull { g ->
            val score = g.userScore() ?: return@mapNotNull null
            val mine = movesByGame.getValue(g.gameId).filter { it.playerColor == g.userColor }
            if (mine.isEmpty()) return@mapNotNull null
            val ratingDiff = g.opponentRating()?.let { o -> g.userRating()?.let { u -> o - u } }
            GameRecord(
                gameId = g.gameId, userColor = g.userColorEnum(), userScore = score, speed = g.speed, rated = g.rated,
                eco = g.eco, openingName = g.openingName, playedAtUtc = g.playedAtUtc, opponentRatingDiff = ratingDiff,
                moves = mine.map { it.toDomain() },
                timeTroublePlies = mine.filter { it.timeTrouble }.map { it.ply }.toSet(),
                hasClocks = g.clocks().isNotEmpty(),
            )
        }
        if (records.isEmpty()) return InsightsUi(eligibleGames = analysed.size)
        val byOpening = Stats.groupBy(records, cfg) { r -> r.openingName?.substringBefore(':')?.trim() ?: r.eco }
            .toList().sortedByDescending { it.second.games }.take(10).map { it.first.toString() to it.second }
        val fmt = SimpleDateFormat("yyyy-MM", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val trend = Stats.groupBy(records, cfg) { r -> fmt.format(Date(r.playedAtUtc)) }
            .toSortedMap().map { (k, a) -> TrendPoint(k, a.meanGameAccuracy, a.blunderRate, a.mistakeRate, a.games, a.moves) }
        return InsightsUi(
            records = records,
            overall = Stats.aggregate(records, cfg),
            byColor = Stats.groupBy(records, cfg) { it.userColor.name },
            bySpeed = Stats.groupBy(records, cfg) { it.speed },
            byPhase = Stats.byPhase(records, cfg),
            byOpening = byOpening,
            trend = trend,
            eligibleGames = analysed.size,
        )
    }
}
