package app.chesslab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chesslab.GameModel
import app.chesslab.Stage
import app.chesslab.human.Who
import app.chesslab.insight.Anatomy
import app.chesslab.insight.Structures
import app.chesslab.lichess.Game
import app.chesslab.review.Review
import app.chesslab.review.SideStats
import app.chesslab.review.Story
import app.chesslab.review.Turn
import app.chesslab.review.Why

@Composable
internal fun Button(text: String, modifier: Modifier = Modifier, main: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) = Box(
    modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(6.dp)).background(if (main && enabled) Ink.gold else Ink.black).border(1.dp, if (main && enabled) Ink.gold else Ink.edge, RoundedCornerShape(6.dp))
        .clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp), Alignment.Center,
) { T(text, size = 15.sp, color = if (!enabled) Ink.mute else if (main) Ink.black else Ink.text, weight = 600, align = TextAlign.Center) }

private fun time(cs: Int?): String = if (cs == null) "–" else if (cs < 6000) "${Math.round(cs / 100f)}s" else "%d:%02d".format(cs / 6000, cs / 100 % 60)

@Composable
fun SummaryScreen(m: GameModel, onBack: () -> Unit) {
    val g = m.game
    val tracks by m.tracks.collectAsStateWithLifecycle(); val gm = tracks[Who.MASTERS].orEmpty()
    val r by m.review.collectAsStateWithLifecycle(); val progress by m.progress.collectAsStateWithLifecycle(); val guide by m.guide.collectAsStateWithLifecycle()
    val stops by m.stops.collectAsStateWithLifecycle(); val study by m.study.collectAsStateWithLifecycle()
    val read = gm.size.toFloat() / g.positions.count { it.legalMoves.isNotEmpty() }.coerceAtLeast(1)
    val ready = r != null && read >= 1f
    Column(Modifier.fillMaxSize().background(Ink.black)) {
        Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) { Tap("‹", "Back to games", 22.sp) { onBack() }; T("Summary", size = 13.sp, color = Ink.soft) }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Header(g) }
            item {
                Column(Modifier.padding(horizontal = 16.dp).padding(top = 14.dp)) {
                    val review = r
                    if (review != null && ready) remember(review) { Story.tell(g, review, gm.mapValues { it.value.odds }) }.forEach { T(it, Modifier.padding(bottom = 8.dp), 15.sp) }
                    else {
                        val all = if (progress < 0) read else (read + progress) / 2
                        T(if (progress < 0) "Stockfish could not run, so there is no review for this game. You can still explore it." else "Reading the game… ${(all * 100).toInt()}%", size = 15.sp, color = Ink.soft)
                        Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp).height(3.dp).background(Ink.line)) { Box(Modifier.fillMaxWidth(all.coerceIn(0f, 1f)).fillMaxHeight().background(Ink.gold)) }
                    }
                }
            }
            item { Section("Win chances, if grandmasters were playing", ""); Flow(g, gm, -1) { m.explore(it) } }
            item { Stats(g, r, called(g, gm, true), called(g, gm, false)) }
            r?.takeIf { it.moments.isNotEmpty() }?.let { v -> item { Moments(g, v) { m.explore(it) } } }
            if (stops.isNotEmpty()) item { Stops(g, stops) { m.startStudy(it) } }
        }
        Rule()
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button("Explore", Modifier.weight(.8f)) { m.explore() }
            Button("Positions" + if (stops.isEmpty()) "" else " · ${stops.size}", Modifier.weight(1.1f), true, stops.isNotEmpty()) { m.startStudy() }
            val n = r?.moments?.size ?: 0; val on = guide != null && guide?.stage != Stage.DONE
            Button(if (r == null || n == 0) "Moves" else if (on) "Moves, resume" else "Moves · $n", Modifier.weight(1.1f), true, n > 0) { m.startGuide() }
        }
    }
}

@Composable
private fun Header(g: Game) = Column(Modifier.padding(horizontal = 16.dp).padding(top = 6.dp)) {
    for (w in listOf(true, false)) {
        val p = if (w) g.white else g.black
        val score = when (g.result) { "1–0" -> if (w) "1" else "0"; "0–1" -> if (w) "0" else "1"; "½–½" -> "½"; else -> "" }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(11.dp).height(11.dp).background(if (w) Ink.winWhite else Ink.winBlack).border(1.dp, Ink.mute))
            Row(Modifier.weight(1f).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                T(p.name, Modifier.weight(1f, false), 26.sp, lines = 1, family = Serif); T("${p.rating ?: ""}", Modifier.padding(start = 8.dp), 13.sp, Ink.mute)
            }
            T(score, size = 26.sp, family = Serif, color = if (score == "1") Ink.gold else Ink.text)
        }
    }
    val tc = g.minutes?.let { "$it+${g.increment}" }
    T(listOfNotNull(g.opening, listOfNotNull(g.speed.replaceFirstChar { it.uppercase() }, tc).joinToString(" ")).joinToString(" · "), Modifier.padding(top = 6.dp), 12.sp, Ink.soft)
}

@Composable
private fun Stats(g: Game, r: Review?, wc: Triple<Int, Int, Int>, bc: Triple<Int, Int, Int>) = Column {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 16.dp, bottom = 6.dp)) {
        T("In numbers", Modifier.weight(1f), 15.sp, weight = 500)
        T(g.white.name, Modifier.width(92.dp), 12.sp, Ink.soft, lines = 1, align = TextAlign.End); T(g.black.name, Modifier.width(92.dp), 12.sp, Ink.soft, lines = 1, align = TextAlign.End)
    }
    @Composable
    fun line(label: String, a: String, b: String) {
        Rule(Modifier.padding(horizontal = 16.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp)) { T(label, Modifier.weight(1f), 14.sp, Ink.soft); T(a, Modifier.width(92.dp), 14.sp, weight = 500, align = TextAlign.End); T(b, Modifier.width(92.dp), 14.sp, weight = 500, align = TextAlign.End) }
    }
    fun f(s: SideStats?, x: (SideStats) -> String?) = s?.let(x) ?: "–"
    val w = r?.white; val b = r?.black
    line("Accuracy", f(w) { s -> s.accuracy?.let { "$it%" } }, f(b) { s -> s.accuracy?.let { "$it%" } })
    line("Engine’s first choice", f(w) { "${it.best} of ${it.moves}" }, f(b) { "${it.best} of ${it.moves}" })
    fun gm(c: Triple<Int, Int, Int>) = if (c.third == 0) "–" else "${c.first} of ${c.third}"
    line("A grandmaster’s likely move", gm(wc), gm(bc))
    line("Blunders", f(w) { "${it.blunders}" }, f(b) { "${it.blunders}" })
    line("Mistakes", f(w) { "${it.mistakes}" }, f(b) { "${it.mistakes}" })
    line("Inaccuracies", f(w) { "${it.inaccuracies}" }, f(b) { "${it.inaccuracies}" })
    if (g.clocks.size > 4) {
        line("Average think", f(w) { time(it.average) }, f(b) { time(it.average) })
        line("Longest think", f(w) { time(it.longest) }, f(b) { time(it.longest) })
        fun on(s: SideStats?) = s?.longestPly?.let { Why.line(g.positions[it], listOf(g.moves[it])) } ?: "–"
        line("… spent on", on(w), on(b))
    }
}

/** Quiet positions where the character of the game changed: the material for the position exercise. */
@Composable
private fun Stops(g: Game, stops: List<Int>, go: (Int) -> Unit) = Column {
    Section("Positions to understand", "structure, weak points, plans")
    stops.forEachIndexed { i, ply ->
        val p = g.positions[ply]; val name = remember(ply) { Anatomy(p).let { a -> if (a.endgame) "Endgame" else Structures.of(a)?.name ?: "Free structure" } }
        Rule(Modifier.padding(horizontal = 16.dp))
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Study this position", role = Role.Button) { go(i) }.heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            T("After " + Why.line(g.positions[ply - 1], listOf(g.moves[ply - 1])), Modifier.width(132.dp), 15.sp, weight = 500, lines = 1)
            T(name, Modifier.weight(1f), 13.sp, Ink.soft, lines = 1, align = TextAlign.End)
        }
    }
}

@Composable
private fun Moments(g: Game, r: Review, go: (Int) -> Unit) = Column {
    Section("Moves to find", "the review guide")
    for (k in r.moments) {
        val w = g.positions[k.ply].white
        Rule(Modifier.padding(horizontal = 16.dp))
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = "See it on the board", role = Role.Button) { go(k.ply) }.heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(9.dp).height(9.dp).background(if (w) Ink.winWhite else Ink.winBlack).border(1.dp, Ink.mute))
            T(Why.line(g.positions[k.ply], listOf(g.moves[k.ply])), Modifier.padding(start = 10.dp).width(96.dp), 15.sp, weight = 500, lines = 1)
            T((if (w) g.white else g.black).name, Modifier.weight(1f), 13.sp, Ink.soft, lines = 1)
            T(when (k.turn) { Turn.BLUNDER -> "Blunder"; Turn.MISTAKE -> "Mistake"; Turn.FOUND -> "Hard move, found" }, size = 13.sp, color = if (k.turn == Turn.FOUND) Ink.good else if (k.turn == Turn.BLUNDER) Ink.bad else Ink.gold)
        }
    }
}
