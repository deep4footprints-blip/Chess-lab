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
import androidx.compose.runtime.mutableIntStateOf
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
import app.chesslab.Compare
import app.chesslab.GameModel
import app.chesslab.Guide
import app.chesslab.Result
import app.chesslab.Stage
import app.chesslab.chess.Position
import app.chesslab.chess.sqName
import app.chesslab.human.Odds
import app.chesslab.human.percents

import app.chesslab.review.Turn
import app.chesslab.review.Why
import kotlin.math.abs

@Composable
fun GuideScreen(m: GameModel, flipped: Boolean, flip: () -> Unit) {
    val g = m.game; val guide = m.guide.collectAsStateWithLifecycle().value ?: return
    val spot by m.spot.collectAsStateWithLifecycle(); val compare by m.compare.collectAsStateWithLifecycle(); val playing by m.playing.collectAsStateWithLifecycle()
    val pos = remember(spot) { m.position(spot) }
    val depth = spot.ply + spot.branch.size; var before by remember { mutableIntStateOf(depth) }; val forward = depth == before + 1
    LaunchedEffect(depth) { before = depth }
    Column(Modifier.fillMaxSize().background(Ink.black)) {
        Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) {
            Tap("‹", "Back to the summary", 22.sp) { m.summary() }
            T(if (guide.stage == Stage.DONE) "Review guide" else "Moment ${guide.at + 1} of ${guide.moments.size}", size = 13.sp, color = Ink.soft)
            Row(Modifier.weight(1f).padding(start = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                guide.moments.indices.forEach { i -> Box(Modifier.width(10.dp).height(4.dp).background(guide.results[i]?.let { if (it.found) Ink.good else Ink.bad } ?: if (i == guide.at && guide.stage != Stage.DONE) Ink.text else Ink.edge)) }
            }
            Tap("Flip", "Flip the board", 13.sp) { flip() }
        }
        if (guide.stage == Stage.DONE) { Done(m, guide); return@Column }
        PlayerStrip(g, pos, spot, flipped)
        BoardView(pos, spot.branch.lastOrNull() ?: g.moves.getOrNull(spot.ply - 1), flipped, emptyList(), forward, { m.guess(it) }, enabled = guide.stage == Stage.MOVE,
            hint = if (guide.stage == Stage.MOVE && guide.hint) guide.moment.best.moves[0].from else -1)
        PlayerStrip(g, pos, spot, !flipped)
        Rule()
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) { Panel(m, guide, compare[guide.moment.ply], playing) }
        if (guide.stage == Stage.ANSWER) { Rule(); Button(if (guide.at + 1 < guide.moments.size) "Next moment" else "See how you did", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), true) { m.next() } }
    }
}

@Composable
private fun Panel(m: GameModel, guide: Guide, compare: Compare?, playing: Boolean) {
    val g = m.game; val k = guide.moment; val p = g.positions[k.ply]; val name = (if (p.white) g.white else g.black).name
    when (guide.stage) {
        Stage.RUNNING -> {
            T("Fast-forwarding to move ${p.fullmove}", size = 18.sp, weight = 500)
            Button("Skip ahead", Modifier.padding(top = 14.dp).fillMaxWidth()) { m.skipRun() }
        }
        Stage.MOVE, Stage.CHECKING -> {
            T("What should ${if (p.white) "White" else "Black"} play?", size = 20.sp, weight = 500)
            val last = if (k.ply > 0) "${(if (p.white) g.black else g.white).name} just played ${Why.line(g.positions[k.ply - 1], listOf(g.moves[k.ply - 1]))}. " else ""
            T(if (guide.stage == Stage.CHECKING) "Checking your move…" else last + "Play your move for $name on the board.", Modifier.padding(top = 6.dp), 14.sp, Ink.soft)
            if (guide.hint) T("Use the ${listOf("", "pawn", "knight", "bishop", "rook", "queen", "king")[abs(p[k.best.moves[0].from])]} on ${sqName(k.best.moves[0].from)}.", Modifier.padding(top = 8.dp), 14.sp, Ink.gold)
            Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button("Hint", Modifier.weight(1f), enabled = !guide.hint && guide.stage == Stage.MOVE) { m.hint() }
                Button("Show me", Modifier.weight(1f), enabled = guide.stage == Stage.MOVE) { m.giveUp() }
            }
        }
        Stage.MISSED -> {
            T("Not the move", size = 20.sp, color = Ink.bad, weight = 500)
            T(guide.note.orEmpty(), Modifier.padding(top = 6.dp), 15.sp)
            Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button("Show me", Modifier.weight(1f)) { m.giveUp() }; Button("Try again", Modifier.weight(1f), true) { m.retry() }
            }
        }
        Stage.WHY, Stage.ANSWER -> Explain(m, guide, p, name, compare, playing)
        Stage.DONE -> {}
    }
}

@Composable
private fun Explain(m: GameModel, guide: Guide, p: Position, name: String, compare: Compare?, playing: Boolean) {
    val k = guide.moment; val line = guide.answer ?: k.best; val move = Why.line(p, line.moves.take(1)); val best = line.moves[0] == k.best.moves[0]
    T(if (guide.gaveUp) "The move was $move" else if (best) "Yes, $move" else "Yes, $move is just as good", size = 20.sp, color = if (guide.gaveUp) Ink.text else Ink.good, weight = 500)
    if (guide.stage == Stage.WHY) {
        T("What does it do?", Modifier.padding(top = 4.dp, bottom = 10.dp), 14.sp, Ink.soft)
        guide.options.forEach { o -> Choice(o.claim, Ink.edge, Ink.text) { m.pickWhy(o) } }
        return
    }
    val right = guide.reasons.firstOrNull()
    if (guide.picked != null && right != null) {
        if (guide.picked == right.kind) T("${right.kind.claim}. You had the reason too.", Modifier.padding(top = 4.dp), 14.sp, Ink.good)
        else T("Not because “${guide.picked.claim.removePrefix("It ")}”. ${right.kind.claim}.", Modifier.padding(top = 4.dp), 14.sp, Ink.bad)
    }
    if (guide.reasons.isEmpty()) T("It is clearly the strongest here, but there is no single tactic behind it. Play the line to see where it leads.", Modifier.padding(top = 10.dp), 15.sp)
    guide.reasons.take(2).forEach { T(it.text, Modifier.padding(top = 10.dp), 15.sp) }
    if (!best) T("The engine’s first choice was ${Why.line(p, k.best.moves.take(1))}.", Modifier.padding(top = 8.dp), 13.sp, Ink.soft)
    T("In the game", Modifier.padding(top = 14.dp), 12.sp, Ink.soft)
    T(if (k.turn == Turn.FOUND) "$name found it." else Why.fault(p, k.played, k.best, k.threat, true), Modifier.padding(top = 2.dp), 15.sp)
    val c = compare?.takeIf { k.turn != Turn.FOUND && it.right.score(p.white) > it.played.score(p.white) }
    if (c != null) {
        T("Win chances between grandmasters, White · draw · Black", Modifier.padding(top = 14.dp, bottom = 4.dp), 12.sp, Ink.soft)
        Chances(Why.sans(p, k.best.moves.take(1))[0], c.right); Chances(Why.sans(p, k.played.moves.take(1))[0], c.played)
    }
    Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(if (playing) "Playing…" else "Play the right line", Modifier.weight(1f), enabled = !playing) { m.playLine(line) }
        if (k.turn != Turn.FOUND) Button("Play the game’s line", Modifier.weight(1f), enabled = !playing) { m.playLine(k.played) }
    }
    T("Open this position in Explore", Modifier.clickable(role = Role.Button) { m.explore(k.ply) }.padding(vertical = 14.dp), 13.sp, Ink.gold)
}

@Composable
private fun Chances(label: String, o: Odds) = Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    val (w, d, b) = o.percents()
    T(label, Modifier.width(70.dp), 14.sp, weight = 500, lines = 1); OddsBar(o, 8, Modifier.weight(1f)); T("$w · $d · $b", Modifier.padding(start = 10.dp).width(84.dp), 13.sp, Ink.soft, lines = 1)
}

@Composable
private fun Choice(text: String, edge: Color, color: Color, onClick: () -> Unit) = Box(
    Modifier.fillMaxWidth().padding(bottom = 8.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(6.dp)).border(1.dp, edge, RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp), Alignment.CenterStart,
) { T(text, size = 15.sp, color = color) }

@Composable
private fun Done(m: GameModel, guide: Guide) = Column(Modifier.fillMaxSize()) {
    val g = m.game; val rs = guide.results.values; val asked = rs.count { it.why != null }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            T("${rs.count { it.found }} of ${guide.moments.size} moves", size = 34.sp, family = Serif)
            T("found on the first try without help" + if (asked > 0) ", and ${rs.count { it.why == true }} of $asked reasons." else ".", Modifier.padding(top = 2.dp, bottom = 16.dp), 14.sp, Ink.soft)
        }
        guide.moments.forEachIndexed { i, k ->
            val p = g.positions[k.ply]; val r: Result? = guide.results[i]
            Rule(Modifier.padding(horizontal = 16.dp))
            Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Do it again", role = Role.Button) { m.revisit(i) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    T(Why.line(p, k.best.moves.take(1)), size = 16.sp, weight = 600)
                    val said = Why.reasons(p, k.best, g.moves.getOrNull(k.ply - 1), k.ply > 0 && g.positions[k.ply - 1].isCapture(g.moves[k.ply - 1]), k.threat, k.played.takeIf { k.turn != Turn.FOUND }, k.cost).firstOrNull()?.kind?.claim
                    T(listOfNotNull(said, if (k.turn == Turn.FOUND) "found in the game" else "played: ${p.san(g.moves[k.ply])}").joinToString(", "), size = 13.sp, color = Ink.soft)
                }
                T(if (r == null) "skipped" else if (r.found) "Found" else "Missed", size = 13.sp, color = if (r?.found == true) Ink.good else Ink.bad)
            }
        }
    }
    Rule()
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button("Start over", Modifier.weight(1f)) { m.startGuide(true) }; Button("Back to summary", Modifier.weight(1f), true) { m.summary() }
    }
}
