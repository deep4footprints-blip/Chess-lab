package app.chesslab

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.chesslab.chess.End
import app.chesslab.chess.Move
import app.chesslab.chess.Position
import app.chesslab.engine.EngineView
import app.chesslab.engine.Line
import app.chesslab.human.Analyst
import app.chesslab.human.Node
import app.chesslab.human.Odds
import app.chesslab.human.Reading
import app.chesslab.human.View
import app.chesslab.human.Who
import app.chesslab.human.then
import app.chesslab.insight.Answer
import app.chesslab.insight.Ask
import app.chesslab.insight.Focus
import app.chesslab.insight.Insight
import app.chesslab.insight.Masters
import app.chesslab.insight.Plan
import app.chesslab.insight.Reader
import app.chesslab.insight.Studies
import app.chesslab.insight.Study
import app.chesslab.lichess.Game
import app.chesslab.review.Kind
import app.chesslab.review.Review
import app.chesslab.review.Reviewer
import app.chesslab.review.Turn
import app.chesslab.review.Why
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the board is: after [ply] game moves, plus any moves the user added. */
data class Spot(val ply: Int, val branch: List<Move> = emptyList())

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class GameModel(app: Application, val game: Game) : AndroidViewModel(app) {
    private val lab = app as ChessLab
    private val we = game.white.rating ?: game.black.rating ?: 1500
    private val be = game.black.rating ?: game.white.rating ?: 1500

    val spot = MutableStateFlow(Spot(0))
    val who = MutableStateFlow(Who.MASTERS)
    val page = MutableStateFlow(Page.SUMMARY)
    /** The answer for the spot on the board, or null while the network is thinking. */
    val view = MutableStateFlow<Pair<Spot, View>?>(null)
    val engine = MutableStateFlow<Pair<Spot, EngineView>?>(null)
    /** Readings for every game position so far, for the graph and the "called it" count. */
    val tracks = MutableStateFlow<Map<Who, Map<Int, Reading>>>(emptyMap())
    val review = MutableStateFlow<Review?>(null)
    /** How far the review has come, 0 to 1, or -1 if the engine could not run. */
    val progress = MutableStateFlow(0f)
    val guide = MutableStateFlow<Guide?>(null)
    val compare = MutableStateFlow<Map<Int, Compare>>(emptyMap())
    val sound = MutableStateFlow(lab.store.sound)
    /** The position exercise, or null before it is opened. */
    val study = MutableStateFlow<Study?>(null)
    /** Game positions worth reading, once the review has found them. */
    val stops = MutableStateFlow<List<Int>>(emptyList())
    /** A reading of one position asked for from Explore. */
    val reading = MutableStateFlow<Study?>(null)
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

    private val open = game.positions.indices.filter { game.positions[it].end == End.NONE }

    private suspend fun fill(w: Who) {
        for (chunk in open.filter { it !in tracks.value[w].orEmpty() }.chunked(2)) {
            val r = lab.analyst.read(w, chunk.map { node(Spot(it)) })
            tracks.value = tracks.value + (w to tracks.value[w].orEmpty() + chunk.zip(r))
        }
    }

    /** Win chances between grandmasters once the captures in a line are over. */
    private suspend fun odds(ply: Int, l: Line): Odds? {
        val p = game.positions[ply]; val s = Spot(ply, l.moves.take(Why.haul(p, l.moves, p.white).plies.coerceAtLeast(1)))
        return Analyst.finished(position(s)) ?: lab.analyst.read(Who.MASTERS, listOf(node(s))).first().odds
    }

    init {
        viewModelScope.launch {
            combine(spot, who, page) { s, w, g -> Triple(s, w, g) }.collectLatest { (s, w, g) ->
                if (g != Page.EXPLORE) return@collectLatest // the other pages do not show it, and it would slow them down
                if (position(s).end != End.NONE) { view.value = null; return@collectLatest }
                try { lab.analyst.view(w, node(s)).collect { view.value = s to it } }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Throwable) { error.value = "The human-move network could not run: ${e.message}" }
            }
        }
        viewModelScope.launch {
            who.collectLatest { w ->
                try { fill(w); if (w != Who.MASTERS) fill(Who.MASTERS) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { }
            }
        }
        viewModelScope.launch {
            val t = System.nanoTime()
            val r = withContext(Dispatchers.IO) { lab.store.review(game) }
                ?: Reviewer(lab.stockfish).review(game) { progress.value = it }?.also { withContext(Dispatchers.IO) { lab.store.keep(game, it) } }
            progress.value = if (r == null) -1f else 1f; review.value = r
            if (r != null) stops.value = withContext(Dispatchers.Default) { Studies.stops(game, r.scores, lab.stockfish) }
            android.util.Log.i("chesslab", "review of ${game.moves.size} moves in ${(System.nanoTime() - t) / 1_000_000} ms")
            // The comparison needs the grandmaster network; wait until it has read the game.
            tracks.first { (it[Who.MASTERS]?.size ?: 0) >= open.size }
            for (m in r?.moments.orEmpty()) try {
                val right = odds(m.ply, m.best); val played = odds(m.ply, m.played)
                if (right != null && played != null) compare.value = compare.value + (m.ply to Compare(right, played))
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { }
            stops.value.firstOrNull()?.let { understand(Spot(it)) } // so the first one is ready when it is opened
        }
        viewModelScope.launch {
            combine(view, showEngine) { v, on -> v.takeIf { on && it?.second?.top?.isNotEmpty() == true }?.let { it.first to it.second.top.map { c -> c.move } } }
                .debounce(250).collectLatest { q ->
                    if (q == null || engine.value?.first == q.first && engine.value?.second?.moves?.keys?.containsAll(q.second) == true) return@collectLatest
                    lab.stockfish.look(position(q.first), q.second)?.let { engine.value = q.first to it }
                }
        }
    }

    /** Moves the board, with the sound of the move when it goes forward by one. */
    private fun show(s: Spot, volume: Float = 1f) {
        val old = spot.value; spot.value = s
        val m = if (s.ply == old.ply && s.branch.size == old.branch.size + 1 && s.branch.dropLast(1) == old.branch) s.branch.last()
            else if (s.ply == old.ply + 1 && s.branch.isEmpty() && old.branch.isEmpty()) game.moves[old.ply] else return
        if (volume > 0) lab.sounds.play(Sound.of(position(old), m), volume)
    }

    fun go(ply: Int) { stop(); spot.value = Spot(ply.coerceIn(0, game.moves.size)) }

    fun step(d: Int) {
        stop(); val s = spot.value
        if (d < 0 && (s.ply > 0 || s.branch.isNotEmpty())) lab.sounds.play(Sound.MOVE, .6f)
        show(when {
            s.branch.isNotEmpty() -> if (d < 0) s.copy(branch = s.branch.dropLast(1)) else s
            else -> Spot((s.ply + d).coerceIn(0, game.moves.size))
        })
    }

    /** Plays a move on the board. Following the game stays in the game; anything else starts a line of your own. */
    fun play(m: Move, keepPlaying: Boolean = false) {
        if (!keepPlaying) stop()
        val s = spot.value
        if (m !in position(s).legalMoves) return
        show(if (s.branch.isEmpty() && game.moves.getOrNull(s.ply) == m) Spot(s.ply + 1) else s.copy(branch = s.branch + m))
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
                show(s.copy(branch = s.branch + v.reading.moves.first().move))
            }
            playing.value = false
        }
    }

    fun stop() { auto?.cancel(); auto = null; playing.value = false }

    fun setEngine(on: Boolean) { lab.store.engine = on; showEngine.value = on }

    fun setSound(on: Boolean) { lab.store.sound = on; sound.value = on; if (on) lab.sounds.play(Sound.MOVE) }

    fun explore(ply: Int? = null) { stop(); if (ply != null) spot.value = Spot(ply); page.value = Page.EXPLORE }
    /** Leaves any side line behind, so that Explore opens on the game itself. */
    fun summary() { back(); page.value = Page.SUMMARY }

    // ---- reading positions

    private val insights = HashMap<Spot, kotlinx.coroutines.Deferred<Insight?>>()

    /** Works a position out once and remembers it. */
    private fun understand(s: Spot): kotlinx.coroutines.Deferred<Insight?> = insights.getOrPut(s) {
        viewModelScope.async {
            val t = System.nanoTime()
            try {
                withContext(Dispatchers.Default) {
                    Reader(lab.stockfish, lab.stockfish, Masters { lines -> lab.analyst.read(Who.MASTERS, lines.map { Node(it, "r${it.size}@" + it.takeLast(8).joinToString("|") { p -> p.fen() }, we, be) }) }).read(game.positions.take(s.ply) + s.branch.runningFold(game.positions[s.ply]) { p, m -> p.play(m) })
                }.also { android.util.Log.i("chesslab", "read a position in ${(System.nanoTime() - t) / 1_000_000} ms: ${it?.headline}") }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Throwable) { android.util.Log.e("chesslab", "reading failed", e); insights.remove(s); null }
        }
    }

    fun startStudy(at: Int? = null, again: Boolean = false) {
        val list = stops.value; if (list.isEmpty()) return
        page.value = Page.READ; val old = study.value
        if (old != null && !again && !old.over && (at == null || at == old.at)) { stop(); spot.value = Spot(old.ply); return }
        stopAt(Study(list, at ?: 0, results = if (again || old?.over == true) emptyMap() else old?.results.orEmpty()))
    }

    private fun stopAt(s: Study) {
        stop(); show(Spot(s.ply)); study.value = s
        viewModelScope.launch {
            val x = understand(Spot(s.ply)).await()
            study.update { if (it?.ply == s.ply && it.insight == null) it.copy(insight = x, failed = x == null, asks = if (x == null) emptyList() else Studies.asks(x, game.positions[s.ply].white)) else it }
            s.stops.getOrNull(s.at + 1)?.let { understand(Spot(it)) }
        }
    }

    /** Taps on the board while a question wants squares. */
    fun touch(sq: Int) {
        val s = study.value ?: return; if (s.answer != null) return; val p = game.positions[s.ply]
        when (s.ask) {
            Ask.WEAK -> study.value = s.copy(marks = if (sq in s.marks) s.marks - sq else if (s.marks.size < 6) s.marks + sq else s.marks)
            Ask.PIECE -> if (p[sq] != 0 && (p[sq] > 0) == p.white && kotlin.math.abs(p[sq]) in 2..4) reply(Studies.judge(s.insight!!, Ask.PIECE, p.white, marks = setOf(sq)))
            else -> {}
        }
    }

    fun say(level: Int? = null, choice: String? = null) {
        val s = study.value ?: return; val q = s.ask ?: return; if (s.answer != null || s.insight == null) return
        reply(Studies.judge(s.insight, q, game.positions[s.ply].white, level, s.marks, choice))
    }

    private fun reply(a: Answer) {
        val s = study.value ?: return; val q = s.ask ?: return
        lab.sounds.play(if (a.right) Sound.RIGHT else Sound.WRONG); lab.store.mark(q, a.right)
        study.value = s.copy(answer = a, results = s.results + (s.at to s.results[s.at].orEmpty() + (q to a.right)))
    }

    fun nextAsk() { stop(); study.value?.let { s -> spot.value = Spot(s.ply); study.value = s.copy(step = s.step + 1, marks = emptySet(), answer = null, focus = null) } }
    /** Goes straight to the full reading. */
    fun tellAll() { study.value?.let { s -> study.value = s.copy(step = s.asks.size, marks = emptySet(), answer = null, focus = null) } }
    fun nextStop() { val s = study.value ?: return; if (s.at + 1 < s.stops.size) stopAt(Study(s.stops, s.at + 1, results = s.results)) else { stop(); study.value = s.copy(over = true) } }

    /** Reads whatever is on the board in Explore. */
    fun readHere() {
        val s = spot.value; stop(); page.value = Page.HERE; reading.value = Study(listOf(s.ply), 0)
        viewModelScope.launch { val x = understand(s).await(); if (spot.value.ply == s.ply && page.value == Page.HERE) reading.update { it?.copy(insight = x, failed = x == null) } }
        here = s
    }
    private var here = Spot(0)
    fun leaveReading() { stop(); spot.value = here; page.value = Page.EXPLORE }

    fun focus(f: Focus) {
        stop(); val base = if (page.value == Page.HERE) here else Spot(study.value?.ply ?: return); spot.value = base
        (if (page.value == Page.HERE) reading else study).update { it?.copy(focus = if (it.focus?.id == f.id) null else f) }
    }

    /** Shows on the board how a plan is carried out. */
    fun playPlan(x: Plan) {
        val base = if (page.value == Page.HERE) here else Spot(study.value?.ply ?: return); stop(); playing.value = true
        (if (page.value == Page.HERE) reading else study).update { it?.copy(focus = null) }
        auto = viewModelScope.launch {
            spot.value = base; delay(450)
            for (m in x.line) { show(spot.value.let { it.copy(branch = it.branch + m) }); delay(850) }
            delay(900); playing.value = false
        }
    }

    fun skill(q: Ask) = lab.store.skill(q)

    // ---- the review guide

    /** Opens the guide where it was left, or from the first moment. */
    fun startGuide(again: Boolean = false) {
        val r = review.value ?: return; if (r.moments.isEmpty()) return
        page.value = Page.GUIDE
        val g = guide.value
        if (g == null || again || g.stage == Stage.DONE) { stop(); spot.value = Spot(0); guide.value = Guide(r.moments, 0, Stage.RUNNING); run() }
        else if (g.stage == Stage.RUNNING) run() else spot.value = Spot(g.moment.ply, if (g.answer != null) g.answer.moves.take(1) else emptyList())
    }

    /** Plays the game forward to the next moment, quickly. */
    private fun run() {
        stop(); val to = guide.value!!.moment.ply
        auto = viewModelScope.launch {
            val from = if (spot.value.ply <= to) spot.value.ply else 0
            spot.value = Spot(from)
            val gap = (2400L / (to - from).coerceAtLeast(1)).coerceIn(50, 320)
            delay(350)
            for (p in from + 1..to) { show(Spot(p), if (gap >= 110 || p == to) 1f else 0f); delay(if (p == to) 250 else gap) }
            android.util.Log.i("chesslab", "guide-ply $to")
            guide.update { it?.copy(stage = Stage.MOVE) }
        }
    }

    fun skipRun() { if (guide.value?.stage == Stage.RUNNING) { stop(); spot.value = Spot(guide.value!!.moment.ply); guide.update { it?.copy(stage = Stage.MOVE) } } }

    fun guess(m: Move) {
        val g = guide.value ?: return; if (g.stage != Stage.MOVE) return
        val k = g.moment; val p = game.positions[k.ply]; if (m !in p.legalMoves) return
        show(Spot(k.ply, listOf(m))); guide.value = g.copy(stage = Stage.CHECKING)
        viewModelScope.launch {
            val line = (listOf(k.best) + k.others + k.played).firstOrNull { it.moves[0] == m } ?: Reviewer(lab.stockfish).judge(p, m)
            if (guide.value?.stage != Stage.CHECKING || guide.value?.at != g.at) return@launch
            val good = line != null && Reviewer.win(k.best.score, p.white) - Reviewer.win(line.score, p.white) <= 3
            delay(220)
            lab.sounds.play(if (good) Sound.RIGHT else Sound.WRONG)
            if (good) ask(line!!, g.copy(tries = g.tries + 1))
            else guide.value = g.copy(stage = Stage.MISSED, tries = g.tries + 1, note = (if (m == k.played.moves[0]) "That is what was played. " else "") + if (line == null) "${p.san(m)} is not the strongest here." else Why.fault(p, line, k.best, k.threat, false))
        }
    }

    fun retry() { val g = guide.value ?: return; spot.value = Spot(g.moment.ply); guide.value = g.copy(stage = Stage.MOVE) }
    fun hint() { guide.update { it?.copy(hint = true) } }

    fun giveUp() {
        val g = guide.value ?: return; spot.value = Spot(g.moment.ply); show(Spot(g.moment.ply, g.moment.best.moves.take(1)))
        ask(g.moment.best, g.copy(gaveUp = true))
    }

    private fun ask(line: Line, g: Guide) {
        val k = g.moment; val p = game.positions[k.ply]
        val prev = game.moves.getOrNull(k.ply - 1); val took = prev != null && game.positions[k.ply - 1].isCapture(prev)
        val why = Why.reasons(p, line, prev, took, k.threat, k.played.takeIf { k.turn != Turn.FOUND }, k.cost)
        val options = Why.options(p, line, why, k.threat, k.ply)
        val next = g.copy(stage = if (options.isEmpty()) Stage.ANSWER else Stage.WHY, answer = line, reasons = why, options = options, note = null)
        guide.value = if (options.isEmpty()) next.copy(results = next.results + (g.at to Result(!g.gaveUp && !g.hint && g.tries == 1, null))) else next
    }

    fun pickWhy(c: Kind) {
        val g = guide.value ?: return; if (g.stage != Stage.WHY) return
        val right = c == g.reasons.first().kind; lab.sounds.play(if (right) Sound.RIGHT else Sound.WRONG)
        guide.value = g.copy(stage = Stage.ANSWER, picked = c, results = g.results + (g.at to Result(!g.gaveUp && !g.hint && g.tries == 1, right)))
    }

    /** Shows a line on the board, move by move. */
    fun playLine(l: Line) {
        val ply = guide.value?.moment?.ply ?: return; stop(); playing.value = true
        auto = viewModelScope.launch {
            spot.value = Spot(ply); delay(450)
            val p = game.positions[ply]; val n = Why.haul(p, l.moves, p.white).plies.coerceIn(3, 9)
            for (m in l.moves.take(n)) { show(spot.value.let { it.copy(branch = it.branch + m) }); delay(850) }
            playing.value = false
        }
    }

    fun next() {
        val g = guide.value ?: return
        if (g.at + 1 >= g.moments.size) { stop(); guide.value = g.copy(stage = Stage.DONE); return }
        spot.value = Spot(g.moment.ply); guide.value = Guide(g.moments, g.at + 1, Stage.RUNNING, g.results); run()
    }

    fun revisit(i: Int) { val g = guide.value ?: return; guide.value = Guide(g.moments, i, Stage.RUNNING, g.results); run() }
}

enum class Page { SUMMARY, EXPLORE, GUIDE, /** The position exercise. */ READ, /** A reading of the position on the board in Explore. */ HERE }
