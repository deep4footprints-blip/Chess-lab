package app.chesslab.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chesslab.GameModel
import app.chesslab.Page
import app.chesslab.Spot
import app.chesslab.chess.End
import app.chesslab.chess.Position
import app.chesslab.engine.EngineView
import app.chesslab.human.Analyst
import app.chesslab.human.Candidate
import app.chesslab.human.Odds
import app.chesslab.human.Reading
import app.chesslab.human.Who
import app.chesslab.human.pct
import app.chesslab.human.percents
import app.chesslab.lichess.Game
import app.chesslab.lichess.Player

internal fun clock(cs: Int): String { val s = cs / 100; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else if (s < 20) "%d.%d".format(s, cs / 10 % 10) else "%d:%02d".format(s / 60, s % 60) }

/** "14." or "14…" in front of a move. */
internal fun number(p: Position) = if (p.white) "${p.fullmove}." else "${p.fullmove}…"

internal fun numbered(from: Position, sans: List<String>): String {
    var w = from.white; var n = from.fullmove
    return sans.mapIndexed { i, s -> val t = (if (w) "$n." else if (i == 0) "$n…" else "") + s; if (!w) n++; w = !w; t }.joinToString(" ")
}

@Composable
fun GameScreen(m: GameModel, flipAtStart: Boolean, onBack: () -> Unit) {
    var flipped by rememberSaveable { mutableStateOf(flipAtStart) }
    val page by m.page.collectAsStateWithLifecycle()
    BackHandler { if (page == Page.SUMMARY) onBack() else if (page == Page.HERE) m.leaveReading() else if (page == Page.EXPLORE && m.spot.value.branch.isNotEmpty()) m.back() else m.summary() }
    when (page) {
        Page.SUMMARY -> SummaryScreen(m, onBack)
        Page.EXPLORE -> ExploreScreen(m, flipped) { flipped = !flipped }
        Page.GUIDE -> GuideScreen(m, flipped) { flipped = !flipped }
        Page.READ -> StudyScreen(m, flipped) { flipped = !flipped }
        Page.HERE -> HereScreen(m, flipped) { flipped = !flipped }
    }
}

@Composable
private fun ExploreScreen(m: GameModel, flipped: Boolean, flip: () -> Unit) {
    val g = m.game
    val spot by m.spot.collectAsStateWithLifecycle(); val who by m.who.collectAsStateWithLifecycle()
    val shown by m.view.collectAsStateWithLifecycle(); val eng by m.engine.collectAsStateWithLifecycle()
    val tracks by m.tracks.collectAsStateWithLifecycle(); val track = tracks[who].orEmpty(); val error by m.error.collectAsStateWithLifecycle()
    val playing by m.playing.collectAsStateWithLifecycle(); val showEngine by m.showEngine.collectAsStateWithLifecycle()
    val sound by m.sound.collectAsStateWithLifecycle()
    val pos = remember(spot) { m.position(spot) }
    val view = shown?.takeIf { it.first == spot }?.second
    val engine = eng?.takeIf { it.first == spot && showEngine }?.second
    val last = spot.branch.lastOrNull() ?: g.moves.getOrNull(spot.ply - 1)
    val depth = spot.ply + spot.branch.size
    var before by remember { mutableIntStateOf(depth) }
    val forward = depth == before + 1
    LaunchedEffect(depth) { before = depth }

    Column(Modifier.fillMaxSize().background(Ink.black)) {
        Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) {
            Tap("‹", "Back to the summary", 22.sp) { m.summary() }
            T(listOfNotNull(g.opening, g.speed.replaceFirstChar { it.uppercase() }).joinToString(" · "), Modifier.weight(1f), 12.sp, Ink.soft, lines = 1)
            Tap("Flip", "Flip the board", 13.sp) { flip() }
        }
        PlayerStrip(g, pos, spot, flipped)
        BoardView(pos, last, flipped, view?.top.orEmpty().filter { it.p >= .03f }.map { Arrow(it.move, it.p) }, forward, { m.play(it) })
        PlayerStrip(g, pos, spot, !flipped)
        Rule()
        if (spot.branch.isEmpty()) Steps(g, spot, m) else BranchBar(m, spot)
        Rule()
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 28.dp)) {
            item { WinChances(g, view?.reading?.odds ?: Analyst.finished(pos), who) }
            item { Predictor(g, m, pos, spot, view?.top, view?.reading, engine, who, playing, error) }
            item { Button("Explain this position", Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 14.dp), enabled = pos.end == End.NONE) { m.readHere() } }
            item { Who(who, g) { m.who.value = it } }
            item { Section("Win chances through the game", ""); Flow(g, track, spot.ply) { m.go(it) } }
            item { Called(g, track) }
            item { Moves(g, track, spot) { m.go(it) } }
            item {
                Column(Modifier.padding(top = 18.dp)) {
                    Toggle("Show Stockfish beside it", "A second opinion only. It never changes the human numbers.", showEngine) { m.setEngine(!showEngine) }
                    Toggle("Move sounds", "Plays at your media volume.", sound) { m.setSound(!sound) }
                }
            }
        }
    }
}

@Composable
internal fun Toggle(title: String, note: String, on: Boolean, flip: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(role = Role.Switch, onClick = flip).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { T(title, size = 14.sp); T(note, size = 12.sp, color = Ink.soft) }
    T(if (on) "On" else "Off", size = 13.sp, color = if (on) Ink.gold else Ink.soft, weight = 500)
}

@Composable
internal fun Tap(text: String, label: String, size: androidx.compose.ui.unit.TextUnit, enabled: Boolean = true, gold: Boolean = false, onClick: () -> Unit) = Box(
    Modifier.heightIn(min = 42.dp).clickable(enabled, label, Role.Button, onClick).padding(horizontal = 16.dp), contentAlignment = Alignment.Center,
) { T(text, size = size, color = if (!enabled) Ink.line else if (gold) Ink.gold else Ink.text, weight = 500, lines = 1) }

@Composable
internal fun PlayerStrip(g: Game, pos: Position, spot: Spot, white: Boolean) {
    val p = if (white) g.white else g.black
    val cs = (spot.ply - 1 downTo 0).firstOrNull { (it % 2 == 0) == (g.positions[0].white == white) }?.let { g.clocks.getOrNull(it) }
    Row(Modifier.fillMaxWidth().height(28.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(9.dp).height(9.dp).background(if (white) Ink.winWhite else Ink.winBlack).border(1.dp, Ink.mute))
        T(p.name, Modifier.padding(start = 8.dp).weight(1f, false), 13.sp, if (pos.white == white) Ink.text else Ink.soft, if (pos.white == white) 600 else 400, 1)
        p.rating?.let { T("$it", Modifier.padding(start = 8.dp), 12.sp, Ink.mute) }
        }
        if (cs != null && spot.branch.isEmpty()) T(clock(cs), size = 13.sp, color = if (cs < 3000) Ink.bad else Ink.soft)
    }
}

@Composable
private fun Steps(g: Game, spot: Spot, m: GameModel) = Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
    Tap("«", "Start of the game", 20.sp, spot.ply > 0) { m.go(0) }
    Tap("‹", "Previous move", 24.sp, spot.ply > 0) { m.step(-1) }
    T(if (spot.ply == 0) "Start" else "${number(g.positions[spot.ply - 1])} ${g.sans[spot.ply - 1]}" + if (spot.ply == g.moves.size) "   ${g.result}" else "", Modifier.weight(1f), 15.sp, weight = 500, lines = 1, align = TextAlign.Center)
    Tap("›", "Next move", 24.sp, spot.ply < g.moves.size) { m.step(1) }
    Tap("»", "End of the game", 20.sp, spot.ply < g.moves.size) { m.go(g.moves.size) }
}

@Composable
private fun BranchBar(m: GameModel, spot: Spot) {
    val from = m.game.positions[spot.ply]
    val sans = remember(spot) { var p = from; spot.branch.map { val s = p.san(it); p = p.play(it); s } }
    Row(Modifier.fillMaxWidth().height(48.dp).background(Ink.raised), verticalAlignment = Alignment.CenterVertically) {
        Tap("‹", "Take back", 24.sp) { m.step(-1) }
        Column(Modifier.weight(1f)) {
            T("Your line", size = 11.sp, color = Ink.gold)
            T(numbered(from, sans).let { if (it.length > 34) "…" + it.takeLast(33) else it }, size = 13.sp, weight = 500, lines = 1)
        }
        Tap("Back to game", "Back to game", 13.sp, gold = true) { m.back() }
    }
}

@Composable
internal fun Section(title: String, note: String) = Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
    T(title, Modifier.weight(1f), 15.sp, weight = 500); if (note.isNotEmpty()) T(note, size = 12.sp, color = Ink.soft)
}

@Composable
internal fun OddsBar(o: Odds, height: Int, modifier: Modifier = Modifier) {
    val w by animateFloatAsState(o.white, tween(200), label = "w"); val b by animateFloatAsState(o.black, tween(200), label = "b")
    Canvas(modifier.height(height.dp).clip(RoundedCornerShape(2.dp))) {
        drawRect(Ink.winDraw); drawRect(Ink.winWhite, size = Size(size.width * w, size.height))
        drawRect(Ink.winBlack, Offset(size.width * (1 - b), 0f), Size(size.width * b, size.height))
    }
}

@Composable
private fun WinChances(g: Game, o: Odds?, who: Who) = Column(Modifier.padding(horizontal = 16.dp).padding(top = 7.dp)) {
    val (w, d, b) = o?.percents() ?: Triple(-1, -1, -1)
    fun n(i: Int) = if (i < 0) "–" else "$i%"
    Row(Modifier.fillMaxWidth().semantics(true) { contentDescription = if (o == null) "Working out the win chances" else "White wins $w percent, draw $d percent, Black wins $b percent" }, verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) { T(n(w), size = 24.sp, weight = 500); T(if (who == Who.MASTERS) "White wins" else "${g.white.name} wins", size = 12.sp, color = Ink.soft, lines = 1) }
        Column(Modifier.weight(.7f), horizontalAlignment = Alignment.CenterHorizontally) { T(n(d), size = 24.sp, color = Ink.soft, weight = 500); T("Draw", size = 12.sp, color = Ink.soft) }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) { T(n(b), size = 24.sp, weight = 500); T(if (who == Who.MASTERS) "Black wins" else "${g.black.name} wins", size = 12.sp, color = Ink.soft, lines = 1) }
    }
    OddsBar(o ?: Odds(1 / 3f, 1 / 3f, 1 / 3f), 9, Modifier.fillMaxWidth().padding(top = 5.dp))
}

@Composable
private fun Predictor(g: Game, m: GameModel, pos: Position, spot: Spot, top: List<Candidate>?, r: Reading?, e: EngineView?, who: Who, playing: Boolean, error: String?) = Column {
    val side: Player = if (pos.white) g.white else g.black
    val name = if (who == Who.MASTERS) "A grandmaster’s next move" else "${side.name}’s next move"
    if (pos.end != End.NONE) { Section(if (pos.end == End.CHECKMATE) "Checkmate" else "Stalemate", ""); return@Column }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        T(name, Modifier.weight(1f), 15.sp, weight = 500, lines = 1)
        Tap(if (playing) "Stop" else "Play it out", "Let the most likely moves play on", 13.sp, top != null, true) { m.playOut() }
    }
    if (error != null) { T(error, Modifier.padding(16.dp), 13.sp, Ink.bad); return@Column }
    val played = if (spot.branch.isEmpty()) g.moves.getOrNull(spot.ply) else null
    for (i in 0 until (top?.size ?: 3)) {
        val c = top?.get(i)
        Rule(Modifier.padding(horizontal = 16.dp))
        if (c == null) { Box(Modifier.height(53.dp)); continue }
        Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Play ${c.san}", role = Role.Button) { m.play(c.move) }.padding(horizontal = 16.dp, vertical = 5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(c.san, Modifier.width(78.dp), 18.sp, weight = 600, lines = 1)
                Row(Modifier.weight(1f)) { T(c.text, Modifier.weight(1f, false), 13.sp, Ink.soft, lines = 1); if (c.move == played) T("  played", size = 13.sp, color = Ink.gold) }
                T(c.p.pct(), size = 20.sp, weight = 600)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(78.dp)) { c.after?.let { OddsBar(it, 5, Modifier.width(62.dp)) } }
                val a = c.after?.percents()
                T(a?.let { "${it.first} · ${it.second} · ${it.third}" } ?: " ", Modifier.padding(end = 10.dp), 12.sp, Ink.soft, lines = 1)
                T(if (c.then.isEmpty()) "" else numbered(pos.play(c.move), c.then), Modifier.weight(1f), 12.sp, Ink.mute, lines = 1)
                e?.moves?.get(c.move)?.let { T(it.text, Modifier.padding(start = 8.dp), 12.sp, Ink.mute) }
            }
        }
    }
    if (played != null && r != null && top != null && top.none { it.move == played }) {
        Rule(Modifier.padding(horizontal = 16.dp))
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Play the game move") { m.play(played) }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            T(pos.san(played), Modifier.width(82.dp), 18.sp, weight = 600, lines = 1); T("played in the game", Modifier.weight(1f), 13.sp, Ink.gold)
            T((r.moves.firstOrNull { it.move == played }?.p ?: 0f).pct(), size = 21.sp, weight = 600)
        }
    }
    if (e != null) { Rule(Modifier.padding(horizontal = 16.dp)); T("Stockfish ${e.score.text}, prefers ${pos.san(e.best)}", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), 12.sp, Ink.mute) }
    trap(pos, top, e)?.let { Rule(Modifier.padding(horizontal = 16.dp)); T(it, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), 13.sp, Ink.bad) }
}

/** The move most people would play throws the game away: the "tension" moment on the broadcast. */
internal fun trap(pos: Position, top: List<Candidate>?, e: EngineView?): String? {
    val c = top?.firstOrNull() ?: return null; val s = e?.moves?.get(c.move) ?: return null
    val sign = if (pos.white) 1 else -1; val best = e.score.value * sign; val got = s.value * sign
    return if (c.p >= .25f && best - got >= 1.5 && best > -2.5 && got < 2.0 && e.best != c.move) "The natural move is a mistake here. ${pos.san(e.best)} was needed." else null
}

@Composable
private fun Who(who: Who, g: Game, pick: (Who) -> Unit) = Column(Modifier.padding(horizontal = 16.dp).padding(top = 14.dp)) {
    T("Predict as", Modifier.padding(bottom = 6.dp), 12.sp, Ink.soft)
    Row(Modifier.fillMaxWidth().border(1.dp, Ink.line, RoundedCornerShape(6.dp)).clip(RoundedCornerShape(6.dp))) {
        Option("Two grandmasters", "broadcast style", who == Who.MASTERS) { pick(Who.MASTERS) }
        Option("These players", listOfNotNull(g.white.rating, g.black.rating).let { if (it.size == 2) "${it[0]} v ${it[1]}" else "rating unknown" }, who == Who.PLAYERS) { pick(Who.PLAYERS) }
    }
}

@Composable
private fun RowScope.Option(title: String, note: String, on: Boolean, onClick: () -> Unit) = Column(
    Modifier.weight(1f).background(if (on) Ink.press else Ink.black).clickable(role = Role.Tab, onClick = onClick).padding(vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally,
) { T(title, size = 14.sp, color = if (on) Ink.gold else Ink.soft, weight = 500); T(note, size = 12.sp, color = Ink.mute) }

@Composable
internal fun Flow(g: Game, track: Map<Int, Reading>, ply: Int, go: (Int) -> Unit) {
    val n = g.moves.size
    Canvas(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(96.dp).semantics { contentDescription = "Win chances after each move. Tap to jump to a move." }
            .pointerInput(n) { detectTapGestures { go(Math.round(it.x / size.width * n)) } }
            .pointerInput(n) { detectHorizontalDragGestures { c, _ -> c.consume(); go(Math.round((c.position.x / size.width * n).coerceIn(0f, n.toFloat()))) } },
    ) {
        drawRect(Ink.raised)
        val pts = (0..n).mapNotNull { i -> (track[i]?.odds ?: Analyst.finished(g.positions[i]))?.let { i to it } }
        fun x(i: Int) = size.width * i / n.coerceAtLeast(1)
        if (pts.size > 1) {
            val h = size.height; val a = x(pts.first().first); val z = x(pts.last().first)
            drawRect(Ink.winDraw, Offset(a, 0f), Size(z - a, h))
            drawPath(Path().apply { moveTo(a, h); pts.forEach { (i, o) -> lineTo(x(i), h * (1 - o.white)) }; lineTo(z, h); close() }, Ink.winWhite)
            drawPath(Path().apply { moveTo(a, 0f); pts.forEach { (i, o) -> lineTo(x(i), h * o.black) }; lineTo(z, 0f); close() }, Ink.winBlack)
        }
        if (ply >= 0) drawLine(Ink.gold, Offset(x(ply), 0f), Offset(x(ply), size.height), 2.dp.toPx())
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        T("Black above, draw between, White below", Modifier.weight(1f), 12.sp, Ink.mute)
        if (track.size < g.positions.count { it.end == End.NONE }) T("reading ${track.size}/${g.positions.size}", size = 12.sp, color = Ink.mute)
    }
}

/** How often the move played was the one the model expected: the count shown on the broadcast. */
internal fun called(g: Game, track: Map<Int, Reading>, white: Boolean?): Triple<Int, Int, Int> {
    var first = 0; var three = 0; var n = 0
    g.moves.forEachIndexed { i, mv ->
        val r = track[i] ?: return@forEachIndexed
        if (white != null && g.positions[i].white != white) return@forEachIndexed
        n++; val k = r.moves.indexOfFirst { it.move == mv }; if (k == 0) first++; if (k in 0..2) three++
    }
    return Triple(first, three, n)
}

@Composable
private fun Called(g: Game, track: Map<Int, Reading>) = Column {
    Section("Moves the model called", "first · top three")
    for (w in listOf(true, false)) {
        val (a, b, n) = called(g, track, w)
        Rule(Modifier.padding(horizontal = 16.dp))
        Row(Modifier.padding(horizontal = 16.dp, vertical = 9.dp)) {
            T((if (w) g.white else g.black).name, Modifier.weight(1f), 14.sp, lines = 1)
            T(if (n == 0) "–" else "$a of $n", size = 14.sp, weight = 500); T(if (n == 0) "" else "${Math.round(100f * b / n)}%", Modifier.width(64.dp), 14.sp, Ink.soft, align = TextAlign.End)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Moves(g: Game, track: Map<Int, Reading>, spot: Spot, go: (Int) -> Unit) = Column {
    Section("Moves", "chance a human plays it")
    FlowRow(Modifier.padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        g.sans.forEachIndexed { i, s ->
            val p = track[i]?.moves?.firstOrNull { it.move == g.moves[i] }?.p
            Row(Modifier.clip(RoundedCornerShape(4.dp)).background(if (spot.ply == i + 1) Ink.press else Ink.black).clickable { go(i + 1) }.heightIn(min = 40.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (g.positions[i].white || i == 0) T(number(g.positions[i]), Modifier.padding(end = 4.dp), 13.sp, Ink.mute)
                T(s, size = 14.sp, weight = 500)
                if (p != null) T(p.pct(), Modifier.padding(start = 5.dp), 12.sp, if (p < .05f) Ink.gold else Ink.mute)
            }
        }
    }
}
