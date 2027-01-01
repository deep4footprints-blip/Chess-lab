package app.chesslab

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.chesslab.chess.End
import app.chesslab.chess.Move
import app.chesslab.chess.Position
import app.chesslab.engine.EngineView
import app.chesslab.human.Analyst
import app.chesslab.human.Node
import app.chesslab.human.Reading
import app.chesslab.human.View
import app.chesslab.human.Who
import app.chesslab.human.then
import app.chesslab.lichess.Game
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Where the board is: after [ply] game moves, plus any moves the user added. */
data class Spot(val ply: Int, val branch: List<Move> = emptyList())

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class GameModel(app: Application, val game: Game) : AndroidViewModel(app) {
    private val lab = app as ChessLab
    private val we = game.white.rating ?: game.black.rating ?: 1500
    private val be = game.black.rating ?: game.white.rating ?: 1500

    val spot = MutableStateFlow(Spot(0))
    val who = MutableStateFlow(Who.PLAYERS)
    /** The answer for the spot on the board, or null while the network is thinking. */
    val view = MutableStateFlow<Pair<Spot, View>?>(null)
    val engine = MutableStateFlow<Pair<Spot, EngineView>?>(null)
    /** Readings for every game position so far, for the graph and the "called it" count. */
    val track = MutableStateFlow<Map<Int, Reading>>(emptyMap())
    val error = MutableStateFlow<String?>(null)
    val playing = MutableStateFlow(false)
    val showEngine = MutableStateFlow(lab.store.engine)
    private var auto: Job? = null

    fun node(s: Spot): Node {
        var n = Node(game.positions.take(s.ply + 1), game.moves.take(s.ply).joinToString(" ") { it.uci } + "@" + game.positions[0].fen(), we, be)
        for (m in s.branch) n = n.then(m)
        return n
    }

    fun position(s: Spot): Position = s.branch.fold(game.positions[s.ply]) { p, m -> p.play(m) }

    init {
        viewModelScope.launch {
            combine(spot, who) { s, w -> s to w }.collectLatest { (s, w) ->
                if (position(s).end != End.NONE) { view.value = null; return@collectLatest }
                try { lab.analyst.view(w, node(s)).collect { view.value = s to it } }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Throwable) { error.value = "The human-move network could not run: ${e.message}" }
            }
        }
        viewModelScope.launch {
            who.collectLatest { w ->
                track.value = emptyMap()
                val todo = game.positions.indices.filter { game.positions[it].end == End.NONE }
                try {
                    for (chunk in todo.chunked(4)) {
                        val r = lab.analyst.read(w, chunk.map { node(Spot(it)) })
                        track.value = track.value + chunk.zip(r)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { }
            }
        }
        viewModelScope.launch {
            combine(view, showEngine) { v, on -> v.takeIf { on && it?.second?.top?.isNotEmpty() == true }?.let { it.first to it.second.top.map { c -> c.move } } }
                .debounce(250).collectLatest { q ->
                    if (q == null || engine.value?.first == q.first && engine.value?.second?.moves?.keys?.containsAll(q.second) == true) return@collectLatest
                    lab.stockfish.look(position(q.first), q.second)?.let { engine.value = q.first to it }
                }
        }
    }

    fun go(ply: Int) { stop(); spot.value = Spot(ply.coerceIn(0, game.moves.size)) }

    fun step(d: Int) {
        stop(); val s = spot.value
        spot.value = when {
            s.branch.isNotEmpty() -> if (d < 0) s.copy(branch = s.branch.dropLast(1)) else s
            else -> Spot((s.ply + d).coerceIn(0, game.moves.size))
        }
    }

    /** Plays a move on the board. Following the game stays in the game; anything else starts a line of your own. */
    fun play(m: Move, keepPlaying: Boolean = false) {
        if (!keepPlaying) stop()
        val s = spot.value
        if (m !in position(s).legalMoves) return
        spot.value = if (s.branch.isEmpty() && game.moves.getOrNull(s.ply) == m) Spot(s.ply + 1) else s.copy(branch = s.branch + m)
    }

    fun back() { stop(); spot.value = Spot(spot.value.ply) }

    /** Lets the predicted humans carry on from here, one move at a time. */
    fun playOut() {
        if (playing.value) return stop()
        playing.value = true
        auto = viewModelScope.launch {
            repeat(12) {
                val s = spot.value
                if (position(s).end != End.NONE) return@repeat
                val v = view.first { it?.first == s }!!.second
                delay(900)
                spot.value = s.copy(branch = s.branch + v.reading.moves.first().move)
            }
            playing.value = false
        }
    }

    fun stop() { auto?.cancel(); auto = null; playing.value = false }

    fun setEngine(on: Boolean) { lab.store.engine = on; showEngine.value = on }
}
