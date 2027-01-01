package app.chesslab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chesslab.GameModel
import app.chesslab.insight.Ask
import app.chesslab.insight.Focus
import app.chesslab.insight.Insight
import app.chesslab.insight.Plan
import app.chesslab.insight.Reader
import app.chesslab.insight.Studies
import app.chesslab.insight.Study
import app.chesslab.insight.Weak
import app.chesslab.review.Why

private fun name(w: Boolean) = if (w) "White" else "Black"

/** What to point out on the board for the question, the answer, or the line the reader tapped. */
private fun marks(s: Study, white: Boolean): List<Mark> {
    val x = s.insight; val a = s.answer
    s.focus?.let { f -> return f.squares.map { Mark(it, Ink.gold, true) } }
    if (x == null) return emptyList()
    return when {
        a == null -> s.marks.map { Mark(it, Ink.gold, true) }
        s.ask == Ask.WEAK -> { val t = Studies.targets(x).map { it.sq }; val known = x.weak.values.flatten().map { it.sq }; a.marks.map { Mark(it, if (it in known) Ink.good else Ink.bad, true) } + t.filter { it !in a.marks }.map { Mark(it, Ink.good, false) } }
        s.ask == Ask.PIECE -> a.marks.map { Mark(it, if (a.right) Ink.good else Ink.bad, true) } + listOfNotNull(x.worst[white]?.sq?.takeIf { it !in a.marks }?.let { Mark(it, Ink.good, false) })
        s.ask == Ask.PLAN -> Studies.plan(x, white)?.squares.orEmpty().map { Mark(it, Ink.gold, true) }
        s.ask == Ask.DEFENCE -> Studies.defence(x, white)?.squares.orEmpty().map { Mark(it, Ink.gold, true) }
        else -> emptyList()
    }
}

private fun arrows(s: Study, white: Boolean): List<Arrow> = (s.focus?.arrows ?: if (s.answer == null) emptyList() else when (s.ask) {
    Ask.PIECE -> s.insight?.worst?.get(white)?.arrows; Ask.PLAN -> Studies.plan(s.insight!!, white)?.arrows; else -> null
}).orEmpty().map { Arrow(it, .6f) }

@Composable
private fun Board(m: GameModel, s: Study, flipped: Boolean, white: Boolean) {
    val spot by m.spot.collectAsStateWithLifecycle(); val pos = remember(spot) { m.position(spot) }
    val depth = spot.ply + spot.branch.size; var before by remember { mutableIntStateOf(depth) }; val forward = depth == before + 1
    LaunchedEffect(depth) { before = depth }
    val still = spot.branch.isEmpty() || s.focus != null
    PlayerStrip(m.game, pos, spot, flipped)
    BoardView(pos, spot.branch.lastOrNull() ?: m.game.moves.getOrNull(spot.ply - 1), flipped, if (still) arrows(s, white) else emptyList(), forward, {}, enabled = false, marks = if (still) marks(s, white) else emptyList(), onSquare = { m.touch(it) })
    PlayerStrip(m.game, pos, spot, !flipped)
    Rule()
}

@Composable
fun StudyScreen(m: GameModel, flipped: Boolean, flip: () -> Unit) {
    val s = m.study.collectAsStateWithLifecycle().value ?: return; val p = m.game.positions[s.ply]; val playing by m.playing.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(Ink.black)) {
        Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) {
            Tap("‹", "Back to the summary", 22.sp) { m.summary() }
            T(if (s.over) "Positions" else "Position ${s.at + 1} of ${s.stops.size}, after ${Why.line(m.game.positions[s.ply - 1], listOf(m.game.moves[s.ply - 1]))}", Modifier.weight(1f), 13.sp, Ink.soft, lines = 1)
            if (!s.over) Tap("Flip", "Flip the board", 13.sp) { flip() }
        }
        if (s.over) { Score(m, s); return@Column }
        Board(m, s, flipped, p.white)
        val x = s.insight
        key(s.at, s.step, s.answer != null) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                when {
                    s.failed -> T("This position could not be read. You can go on to the next one.", Modifier.padding(horizontal = 16.dp), 15.sp, Ink.soft)
                    x == null -> Column(Modifier.padding(horizontal = 16.dp)) {
                        T("Take a good look first", size = 20.sp, weight = 500)
                        T("${name(p.white)} is to move. Who is better? What is weak on each side? Which piece is doing nothing? What does the other side want?", Modifier.padding(top = 6.dp), 15.sp, Ink.soft)
                        T("Working it out…", Modifier.padding(top = 14.dp), 13.sp, Ink.gold)
                    }
                    s.ask != null -> Question(m, s, x, p.white)
                    else -> Reading(m, s, x, playing)
                }
            }
        }
        if (s.answer != null || s.failed || x != null && s.ask == null || s.ask == Ask.WEAK) {
            Rule()
            val last = s.at + 1 >= s.stops.size
            Button(when { s.failed || s.ask == null -> if (last) "See how you did" else "Next position"; s.answer == null -> "Check"; s.step + 1 < s.asks.size -> "Next question"; else -> "The full picture" },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), true, s.answer != null || s.ask != Ask.WEAK || s.marks.isNotEmpty()) { if (s.failed || s.ask == null) m.nextStop() else if (s.answer == null) m.say() else m.nextAsk() }
        }
    }
}

/** The reading of one position, opened from Explore. */
@Composable
fun HereScreen(m: GameModel, flipped: Boolean, flip: () -> Unit) {
    val s = m.reading.collectAsStateWithLifecycle().value ?: return; val playing by m.playing.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(Ink.black)) {
        Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) { Tap("‹", "Back to Explore", 22.sp) { m.leaveReading() }; T("This position", Modifier.weight(1f), 13.sp, Ink.soft); Tap("Flip", "Flip the board", 13.sp) { flip() } }
        Board(m, s, flipped, true)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
            if (s.insight != null) Reading(m, s, s.insight, playing) else T(if (s.failed) "This position could not be read." else "Working it out…", Modifier.padding(horizontal = 16.dp), 15.sp, if (s.failed) Ink.soft else Ink.gold)
        }
    }
}

@Composable
private fun Question(m: GameModel, s: Study, x: Insight, white: Boolean) = Column(Modifier.padding(horizontal = 16.dp)) {
    val q = s.ask!!; val a = s.answer
    T(when (q) {
        Ask.VERDICT -> "Who is better?"; Ask.WEAK -> "Tap the weakest points"; Ask.PIECE -> "Which ${name(white)} piece needs a better square?"
        Ask.PLAN -> "What should ${name(white)} aim for?"; Ask.DEFENCE -> "${name(white)} wants: ${Studies.plan(x, white)?.name?.replaceFirstChar { it.lowercase() }}. How should ${name(!white)} answer?"
    }, size = 19.sp, weight = 500)
    if (a == null) {
        when (q) {
            Ask.VERDICT -> { T("Before you count anything, go by what you see.", Modifier.padding(top = 2.dp, bottom = 8.dp), 14.sp, Ink.soft); listOf(2, 1, 0, -1, -2).forEach { l -> Pick(Reader.HEAD.getValue(l), true) { m.say(level = l) } } }
            Ask.WEAK -> T("Pawns or squares, on both sides. Look for pawns that no pawn can protect, and squares that no pawn can guard. There ${if (Studies.targets(x).size == 1) "is one" else "are ${Studies.targets(x).size}"} that matter${if (Studies.targets(x).size == 1) "s" else ""} here.", Modifier.padding(top = 4.dp), 14.sp, Ink.soft)
            Ask.PIECE -> T("Tap a knight, bishop or rook. Which one does the least where it stands?", Modifier.padding(top = 4.dp), 14.sp, Ink.soft)
            Ask.PLAN, Ask.DEFENCE -> { T("One of these is what strong play does here.", Modifier.padding(top = 4.dp, bottom = 10.dp), 14.sp, Ink.soft); Studies.options(x, q, white, s.ply).forEach { o -> Pick(o) { m.say(choice = o) } } }
        }
        T("Skip to the full picture", Modifier.clickable(role = Role.Button) { m.tellAll() }.padding(vertical = 14.dp), 13.sp, Ink.gold)
        return@Column
    }
    @Composable fun result(t: String) = T(t, Modifier.padding(top = 4.dp), 15.sp, if (a.right) Ink.good else Ink.bad, 500)
    @Composable fun body(t: String, c: Color = Ink.text) = T(t, Modifier.padding(top = 10.dp), 15.sp, c)
    when (q) {
        Ask.VERDICT -> { result(if (a.right) (if (a.level == x.level) "Right. " else "Fair. ") + "${x.headline}." else "${x.headline}."); x.tactic?.let { body(it, Ink.gold) }; x.verdict.forEach { body(it) } }
        Ask.WEAK -> { val t = Studies.targets(x); val hit = t.count { it.sq in a.marks }; result(if (hit == t.size) "You found ${if (t.size == 1) "it" else "all of them"}." else "$hit of ${t.size}. The outlined squares are the ones you missed."); t.forEach { body(it.text) } }
        Ask.PIECE -> { val w = x.worst.getValue(white); result(if (a.right) (if (w.sq in a.marks) "Right." else "A fair choice. This one is even worse off.") else "That one is doing its job."); body(w.text); x.best[white]?.let { body("The best one: " + it.text.replaceFirstChar { c -> c.lowercase() }, Ink.soft) } }
        Ask.PLAN, Ask.DEFENCE -> { val p = (if (q == Ask.PLAN) Studies.plan(x, white) else Studies.defence(x, white))!!; result(if (a.right) "Right. ${p.name}." else "Not “${a.choice?.replaceFirstChar { it.lowercase() }}”."); if (!a.right) { Studies.because(x, q, white, a.choice)?.let { body(it) }; T("Better: ${p.name.replaceFirstChar { it.lowercase() }}", Modifier.padding(top = 12.dp), 16.sp, Ink.good, 600) }; body(p.why); body(p.how); p.timing?.let { body(it) }; body(p.proof, Ink.soft); Play(m, p) }
    }
}

@Composable
private fun Play(m: GameModel, p: Plan) { val playing by m.playing.collectAsStateWithLifecycle(); if (p.proven) Button(if (playing) "Playing…" else "Show it on the board", Modifier.padding(top = 12.dp).fillMaxWidth(), enabled = !playing) { m.playPlan(p) } }

@Composable
private fun Pick(text: String, tight: Boolean = false, onClick: () -> Unit) = Box(
    Modifier.fillMaxWidth().padding(bottom = if (tight) 5.dp else 8.dp).heightIn(min = if (tight) 40.dp else 46.dp).clip(RoundedCornerShape(6.dp)).border(1.dp, Ink.edge, RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = if (tight) 6.dp else 11.dp), Alignment.CenterStart,
) { T(text, size = 15.sp) }

// ---- the full picture

@Composable
private fun Reading(m: GameModel, s: Study, x: Insight, playing: Boolean) = Column {
    @Composable fun head(t: String) { Rule(Modifier.padding(horizontal = 16.dp).padding(top = 14.dp)); T(t, Modifier.padding(horizontal = 16.dp).padding(top = 14.dp, bottom = 2.dp), 16.sp, weight = 600) }
    @Composable fun line(id: String, title: String?, text: String, f: Focus?) = Row(Modifier.fillMaxWidth().then(if (f == null) Modifier else Modifier.clickable(onClickLabel = "Show on the board", role = Role.Button) { m.focus(f) }).background(if (f != null && s.focus?.id == id) Ink.press else Ink.black).padding(horizontal = 16.dp, vertical = 6.dp)) {
        Column(Modifier.weight(1f)) { if (title != null) T(title, size = 14.sp, weight = 600, color = if (f != null) Ink.gold else Ink.text); T(text, size = 15.sp) }
    }
    Column(Modifier.padding(horizontal = 16.dp)) {
        T(x.headline, size = 26.sp, family = Serif)
        x.tactic?.let { T(it, Modifier.padding(top = 8.dp), 15.sp, Ink.gold) }
        x.verdict.forEach { T(it, Modifier.padding(top = 8.dp), 15.sp) }
        T("Tap anything in gold to see it on the board.", Modifier.padding(top = 10.dp), 12.sp, Ink.soft)
    }
    head("The structure")
    line("structure", x.structure.title, x.structure.text, Focus("structure", x.structure.squares, emptyList()).takeIf { x.structure.squares.isNotEmpty() })
    line("centre", null, x.centre, null)
    for (w in listOf(true, false)) {
        head("${name(w)}’s plan")
        val all = x.plans[w].orEmpty(); var first = true
        for (attack in listOf(true, false)) all.filter { it.attack == attack }.forEachIndexed { i, p -> key(w, p.key) { PlanRow(m, s, p, if (i == 0) (if (attack) "Attack" else "Defence") else (if (attack) "Also possible" else "Also useful"), i == 0, playing) }; first = false }
        if (first) T("Nothing stands out. Improve the worst piece and wait for the other side to commit.", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), 15.sp)
    }
    head("Weak points")
    for (w in listOf(true, false)) { val l: List<Weak> = x.weak[w].orEmpty().take(3); if (l.isEmpty()) line("", null, "${name(w)} has no real weakness.", null) else l.forEach { line("w${it.sq}", null, it.text, Focus("w${it.sq}", listOf(it.sq), emptyList())) } }
    head("The pieces")
    for (w in listOf(true, false)) {
        x.worst[w]?.let { line("p${it.sq}", "${name(w)}’s worst", it.text, Focus("p${it.sq}", listOf(it.sq), it.arrows)) }
        x.best[w]?.let { line("b${it.sq}", "${name(w)}’s best", it.text, Focus("b${it.sq}", listOf(it.sq), emptyList())) }
    }
    if (x.trades.isNotEmpty()) { head("What to trade"); x.trades.forEach { line("", null, it, null) } }
    head("The next move")
    line("", null, x.now, null)
}

@Composable
private fun PlanRow(m: GameModel, s: Study, p: Plan, label: String, open: Boolean, playing: Boolean) {
    var wide by remember { mutableStateOf(open) }; val id = "plan${p.white}${p.key}"; val can = p.squares.isNotEmpty() || p.arrows.isNotEmpty()
    Column(Modifier.fillMaxWidth().background(if (s.focus?.id == id) Ink.press else Ink.black).clickable(onClickLabel = if (wide) "Show on the board" else "Open this plan", role = Role.Button) { if (!wide) wide = true; if (can) m.focus(Focus(id, p.squares, p.arrows)) }.padding(horizontal = 16.dp, vertical = 7.dp)) {
        T(label, size = 12.sp, color = Ink.soft)
        T(p.name, size = 16.sp, weight = 600, color = if (can) Ink.gold else Ink.text)
        if (!wide) return@Column
        T(p.why, Modifier.padding(top = 4.dp), 15.sp); T(p.how, Modifier.padding(top = 6.dp), 15.sp)
        p.timing?.let { T(it, Modifier.padding(top = 6.dp), 15.sp) }
        T(p.proof, Modifier.padding(top = 6.dp), 13.sp, Ink.soft)
        if (p.proven) T(if (playing) "Playing…" else "Show it on the board", Modifier.clickable(!playing, role = Role.Button) { m.playPlan(p) }.padding(vertical = 10.dp), 14.sp, if (playing) Ink.soft else Ink.gold, 500)
    }
}

@Composable
private fun Score(m: GameModel, s: Study) = Column(Modifier.fillMaxSize()) {
    val all = s.results.values.flatMap { it.entries }; val right = all.count { it.value }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            T(if (all.isEmpty()) "All read" else "$right of ${all.size}", size = 34.sp, family = Serif)
            T(if (all.isEmpty()) "You skipped the questions this time." else "questions right in this game.", Modifier.padding(top = 2.dp, bottom = 12.dp), 14.sp, Ink.soft)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) { T("How you read positions", Modifier.weight(1f), 15.sp, weight = 500); T("This game", Modifier.width(84.dp), 12.sp, Ink.soft, align = androidx.compose.ui.text.style.TextAlign.End); T("All games", Modifier.width(84.dp), 12.sp, Ink.soft, align = androidx.compose.ui.text.style.TextAlign.End) }
        val ever = Ask.entries.associateWith { m.skill(it) }
        for (q in Ask.entries) {
            val here = all.filter { it.key == q }; val (r, n) = ever.getValue(q)
            Rule(Modifier.padding(horizontal = 16.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) { T(q.skill, Modifier.weight(1f), 15.sp); T(if (here.isEmpty()) "–" else "${here.count { it.value }} of ${here.size}", Modifier.width(84.dp), 15.sp, align = androidx.compose.ui.text.style.TextAlign.End); T(if (n == 0) "–" else "$r of $n", Modifier.width(84.dp), 15.sp, Ink.soft, align = androidx.compose.ui.text.style.TextAlign.End) }
        }
        val low = ever.filter { it.value.second >= 6 }.minByOrNull { it.value.first.toDouble() / it.value.second }
        T(if (low == null) "After a few more games this will show which part of reading a position you miss most." else "Weakest so far: ${low.key.skill.lowercase()}. Spend your first minute on that in the next position.", Modifier.padding(16.dp), 14.sp, Ink.soft)
    }
    Rule()
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { Button("Start over", Modifier.weight(1f)) { m.startStudy(again = true) }; Button("Back to summary", Modifier.weight(1f), true) { m.summary() } }
}
