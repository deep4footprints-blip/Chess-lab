package app.chesslab.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.chesslab.domain.Color as Side
import app.chesslab.domain.GamePhase
import app.chesslab.domain.MoveLabel
import app.chesslab.engine.EngineStatus
import app.chesslab.insight.ArrowKind
import app.chesslab.insight.Commentary
import app.chesslab.insight.GameReport
import app.chesslab.insight.MarkKind
import app.chesslab.insight.MoveComment
import app.chesslab.insight.MoveFacts
import app.chesslab.insight.Pos
import app.chesslab.insight.SideSummary
import app.chesslab.insight.Story
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

private val BEST_GREEN = Color(0xD92BB673)
private val THREAT_RED = Color(0xCCE5484D)

/** A line being stepped through on the board instead of the game position. */
private data class LinePreview(val title: String, val startFen: String, val moves: List<String>, val sanMoves: List<String>, val step: Int)

private sealed interface ReportState {
    data object Loading : ReportState
    data class Ready(val facts: List<MoveFacts>, val report: GameReport) : ReportState
    data class Failed(val message: String) : ReportState
}

@Composable
fun ReportScreen(id: String, startPly: Int?, onBack: () -> Unit, onRaw: () -> Unit) {
    val app = LocalContext.current.applicationContext as Application
    val vm: GameViewModel = viewModel(key = "game-$id", factory = viewModelFactory { initializer { GameViewModel(app, id) } })
    val ui by vm.ui.collectAsStateWithLifecycle()
    val derived by vm.derived.collectAsStateWithLifecycle()
    val ply by vm.ply.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val engine by vm.engineStatus.collectAsStateWithLifecycle()
    val loadError by vm.loadError.collectAsStateWithLifecycle()
    val uri = LocalUriHandler.current

    var tab by remember { mutableIntStateOf(0) }
    var flipped by remember { mutableStateOf<Boolean?>(null) }
    var preview by remember { mutableStateOf<LinePreview?>(null) }
    var startApplied by remember { mutableStateOf(false) }

    val u = ui
    val state by produceState<ReportState>(ReportState.Loading, u?.analysedPositions, u?.moveByPly?.size, derived.size, u?.plyCount) {
        val uu = u ?: return@produceState
        value = withContext(Dispatchers.Default) {
            try {
                val facts = buildFacts(uu, derived)
                ReportState.Ready(facts, Story.build(uu.game.toMeta(), facts, uu.plyCount))
            } catch (e: Exception) {
                ReportState.Failed("Could not build the report: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    if (u == null) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            TextButton(onClick = onBack) { Text("← Back") }
            Muted(loadError ?: "Loading game…")
        }
        return
    }
    val g = u.game
    val maxPly = u.plyCount
    LaunchedEffect(maxPly) {
        if (!startApplied && maxPly > 0) {
            startApplied = true
            vm.select(startPly ?: 0, maxPly)
        }
    }
    val cur = ply.coerceIn(0, maxPly)
    val isFlipped = flipped ?: (g.userColor == "BLACK")
    val running = progress?.gameId == g.gameId || g.analysisStatus == "RUNNING"
    val ready = state as? ReportState.Ready
    val comment = ready?.report?.comments?.get(cur)
    val facts = ready?.facts?.getOrNull(cur - 1)
    fun go(p: Int) { preview = null; vm.select(p, maxPly) }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("←") }
                Column(Modifier.weight(1f)) {
                    Text("${g.white} – ${g.black}", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    Muted("${g.result} · ${listOfNotNull(g.eco, g.openingName).joinToString(" ").ifEmpty { g.speed }}")
                }
                TextButton(onClick = { flipped = !isFlipped }) { Text("⇅") }
                if (g.lichessUrl.startsWith("http")) TextButton(onClick = { uri.openUri(g.lichessUrl) }) { Text("↗") }
            }
        }
        item { AnalysisStatusCard(vm, u, running, engine is EngineStatus.Ready) }
        item {
            TabRow(selectedTabIndex = tab) {
                listOf("Moves", "Story", "Stats").forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) }
            }
            Spacer(Modifier.height(8.dp))
        }
        if (state is ReportState.Failed) item { Text((state as ReportState.Failed).message, color = MaterialTheme.colorScheme.error) }

        when (tab) {
            0 -> {
                item {
                    val top = if (isFlipped) Side.WHITE else Side.BLACK
                    PlayerStrip(ready?.report?.story?.let { if (top == Side.WHITE) it.white else it.black }, g, top)
                    BoardWithEval(u, derived, cur, isFlipped, comment, preview)
                    PlayerStrip(ready?.report?.story?.let { if (top == Side.WHITE) it.black else it.white }, g, top.opposite())
                }
                item {
                    val pv = preview
                    if (pv != null) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(onClick = { preview = pv.copy(step = (pv.step - 1).coerceAtLeast(0)) }) { Text("◀") }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(pv.title, style = MaterialTheme.typography.labelLarge)
                                Muted(if (pv.step == 0) "start" else pv.sanMoves.take(pv.step).joinToString(" "))
                            }
                            OutlinedButton(onClick = { preview = pv.copy(step = (pv.step + 1).coerceAtMost(pv.moves.size)) }) { Text("▶") }
                            TextButton(onClick = { preview = null }) { Text("✕") }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            OutlinedButton(onClick = { go(0) }) { Text("⏮") }
                            OutlinedButton(onClick = { go(cur - 1) }) { Text("◀") }
                            Text("${if (cur == 0) "Start" else Commentary.moveNo(cur) + (u.positions[cur].san ?: "")}", Modifier.align(Alignment.CenterVertically), fontWeight = FontWeight.SemiBold)
                            OutlinedButton(onClick = { go(cur + 1) }) { Text("▶") }
                            OutlinedButton(onClick = { go(maxPly) }) { Text("⏭") }
                        }
                    }
                }
                item { MoveStrip(u, ready?.report, cur) { go(it) } }
                item {
                    WinChart(
                        es = (0..maxPly).map { derived[it]?.esWhite },
                        markers = markerMap(ready?.report),
                        selected = cur, onSelect = { go(it) }, modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
                item {
                    if (cur == 0) {
                        Section("Start") {
                            Muted("Step through the game with ▶, tap a move in the strip, or tap the graph. Every move gets a verdict, an explanation and the engine's ideas.")
                            ready?.report?.story?.overview?.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                        }
                    } else if (comment != null && facts != null) {
                        MoveCard(comment, facts, onPreview = { title, fen, moves, san -> preview = LinePreview(title, fen, moves, san, 1) })
                        PictureCard(comment)
                    } else Muted("Preparing commentary…")
                }
            }
            1 -> item { StoryTab(ready?.report, u) { p -> tab = 0; go(p) } }
            else -> item {
                StatsTab(ready, u)
                GameCharts(u, derived, cur) { go(it) }
                OutlinedButton(onClick = onRaw, modifier = Modifier.fillMaxWidth()) { Text("Engine details, candidate lines and export") }
            }
        }
        item { Spacer(Modifier.height(40.dp)) }
    }
}

private fun markerMap(r: GameReport?): Map<Int, Color> {
    if (r == null) return emptyMap()
    return r.comments.values.mapNotNull { c ->
        when (c.symbol) {
            "??", "?", "?!" -> c.ply to toneColor(c.tone)
            "!!" -> c.ply to Color(0xFF26C2E0)
            else -> null
        }
    }.toMap()
}

@Composable
private fun AnalysisStatusCard(vm: GameViewModel, u: GameUi, running: Boolean, engineReady: Boolean) {
    val progress by vm.progress.collectAsStateWithLifecycle()
    val p = progress
    var t0 by remember { mutableStateOf<Pair<Long, Int>?>(null) }
    if (p != null && p.gameId == u.game.gameId) {
        if (t0 == null) t0 = System.currentTimeMillis() to p.done
        val start = t0
        val eta = if (start != null && p.done > start.second) {
            val per = (System.currentTimeMillis() - start.first).toDouble() / (p.done - start.second)
            ((p.total - p.done) * per / 1000).toInt()
        } else null
        Section("Analysing with Stockfish") {
            LinearProgressIndicator(progress = { if (p.total == 0) 0f else p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
            Muted("${p.stage}: ${p.done}/${p.total}${eta?.let { " · about ${if (it >= 60) "${it / 60} min ${it % 60} s" else "$it s"} left" } ?: ""}. Commentary fills in as positions are analysed.")
            OutlinedButton(onClick = { vm.cancelAnalysis() }) { Text("Stop") }
        }
        return
    }
    t0 = null
    when {
        running -> {}
        u.game.analysisStatus == "DONE" -> {}
        else -> Section(if (u.game.analysisStatus == "CANCELLED") "Analysis paused" else "Not analysed yet") {
            u.game.analysisError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Button(onClick = { vm.analyzeGameNow() }, enabled = engineReady, modifier = Modifier.fillMaxWidth()) {
                Text(if (u.game.analysisStatus == "CANCELLED") "Resume analysis" else "Analyse this game")
            }
            if (!engineReady) Muted("Engine not ready – see the Engine tab.")
        }
    }
}

@Composable
private fun PlayerStrip(s: SideSummary?, g: app.chesslab.data.GameEntity, side: Side) {
    val name = if (side == Side.WHITE) g.white else g.black
    val rating = if (side == Side.WHITE) g.whiteRating else g.blackRating
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(12.dp).background(if (side == Side.WHITE) WhiteSide else Color(0xFF5B6273), RoundedCornerShape(3.dp)))
        Text("  $name${rating?.let { " ($it)" } ?: ""}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1)
        s?.accuracy?.let { Text("Accuracy ${String.format(Locale.US, "%.0f", it)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
    }
}

@Composable
private fun BoardWithEval(u: GameUi, derived: Map<Int, app.chesslab.data.DerivedMetricsEntity>, cur: Int, flipped: Boolean, c: MoveComment?, preview: LinePreview?) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val boardSize = maxWidth - 20.dp
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (preview != null) {
                var p = Pos.fromFen(preview.startFen)
                var last: String? = null
                for (m in preview.moves.take(preview.step)) { p = p.play(m) ?: break; last = m }
                val next = preview.moves.getOrNull(preview.step)
                EvalBar(derived[cur]?.esWhite, flipped, Modifier.height(boardSize))
                ChessBoard(
                    fen = p.fen(), flipped = flipped, lastMoveUci = last, bestMoveUci = null, modifier = Modifier.size(boardSize),
                    arrows = listOfNotNull(next?.let { arrowFor(it, Color(0xCC7FB0FF)) }),
                )
            } else {
                val pos = u.positions[cur]
                val label = u.moveByPly[cur]?.label
                val arrows = c?.arrows.orEmpty().mapNotNull { a ->
                    when (a.kind) {
                        ArrowKind.PLAYED -> null // shown as the highlighted last move
                        ArrowKind.BEST -> BoardArrow(a.from, a.to, BEST_GREEN)
                        ArrowKind.THREAT -> BoardArrow(a.from, a.to, THREAT_RED)
                    }
                }
                val marks = c?.marks.orEmpty().map { m ->
                    BoardMark(m.square, if (m.kind == MarkKind.HANGING) THREAT_RED else BEST_GREEN)
                }
                EvalBar(derived[cur]?.esWhite, flipped, Modifier.height(boardSize))
                ChessBoard(
                    fen = pos.fen, flipped = flipped, lastMoveUci = pos.uci, bestMoveUci = null, modifier = Modifier.size(boardSize),
                    arrows = arrows, marks = marks,
                    lastMoveColor = if (label != null) LabelColors.of(label).copy(alpha = 0.55f) else Color(0x66F2D544),
                )
            }
        }
    }
}

private fun arrowFor(uci: String, color: Color): BoardArrow? = runCatching {
    BoardArrow(Pos.index(uci.substring(0, 2)), Pos.index(uci.substring(2, 4)), color)
}.getOrNull()

@Composable
private fun MoveStrip(u: GameUi, r: GameReport?, cur: Int, onPly: (Int) -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(cur) { if (cur > 0) state.animateScrollToItem((cur - 1 - 2).coerceAtLeast(0)) }
    LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        itemsIndexed((1..u.plyCount).toList()) { _, p ->
            val c = r?.comments?.get(p)
            val selected = p == cur
            val col = c?.let { toneColor(it.tone) } ?: MaterialTheme.colorScheme.outline
            Column(
                Modifier
                    .background(if (selected) col.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                    .clickable { onPly(p) }.padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("${Commentary.moveNo(p)}${u.positions[p].san.orEmpty()}", style = MaterialTheme.typography.labelLarge)
                Text(c?.symbol ?: "·", color = col, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun Chip(text: String, color: Color) {
    Text(
        text, style = MaterialTheme.typography.labelMedium, color = color,
        modifier = Modifier.background(color.copy(alpha = 0.15f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun MoveCard(c: MoveComment, f: MoveFacts, onPreview: (String, String, List<String>, List<String>) -> Unit) {
    Section(f.label?.display ?: "Move") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SymbolBadge(c.symbol, c.tone)
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text("${Commentary.moveNo(f.ply)}${f.san}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(c.headline, style = MaterialTheme.typography.titleSmall, color = toneColor(c.tone))
            }
            f.accuracy?.let { Text(String.format(Locale.US, "%.0f", it), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        WinShift(f.mover == Side.WHITE, c.moverWinBefore, c.moverWinAfter)
        c.body.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp)) }
        if (c.motifs.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                c.motifs.forEach { Chip(it.label, MaterialTheme.colorScheme.secondary) }
            }
        }
        if (c.bestLine != null && c.bestLineUci.isNotEmpty()) {
            LineRow("Best", c.bestLine, BEST_GREEN) { onPreview("Best line", f.fenBefore, c.bestLineUci, c.bestLine.split(' ').filter { !it.endsWith(".") && !it.endsWith("…") }) }
        }
        if (c.replyLine != null && c.replyLineUci.isNotEmpty()) {
            LineRow("Reply", c.replyLine, THREAT_RED) { onPreview("Their best reply", f.fenAfter, c.replyLineUci, c.replyLine.split(' ').filter { !it.endsWith(".") && !it.endsWith("…") }) }
        }
        if (c.ideas.isNotEmpty()) {
            Text("Ideas", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
            c.ideas.forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium) }
        }
        Muted("Arrows: green = best move, red = opponent's best reply. Highlight colour = verdict.")
    }
}

@Composable
private fun LineRow(label: String, line: String, color: Color, onPlay: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).clickable { onPlay() }, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = color, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(52.dp))
        Text(line, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text("▶", color = color)
    }
}

@Composable
private fun PictureCard(c: MoveComment) {
    Section("Position after the move") {
        c.picture.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp)) }
        val w = c.features.white; val b = c.features.black
        Spacer(Modifier.height(4.dp))
        CompareBar("Material", w.material, b.material)
        CompareBar("King safety", w.kingSafety, b.kingSafety)
        CompareBar("Piece activity", w.mobility, b.mobility)
        CompareBar("Centre control", w.center, b.center)
        CompareBar("Space", w.space, b.space)
        Muted("White on the left, Black on the right. Heuristic indicators to explain the position – the engine's evaluation is what decides.")
    }
}

@Composable
private fun StoryTab(r: GameReport?, u: GameUi, onPly: (Int) -> Unit) {
    if (r == null) { Muted("Building the story…"); return }
    val s = r.story
    Column {
        Text(s.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        if (s.analysedMoves < s.totalMoves) Muted("Based on ${s.analysedMoves} of ${s.totalMoves} analysed moves – it updates as analysis continues.")
        Spacer(Modifier.height(6.dp))
        s.overview.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp)) }
        Section("Accuracy") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                AccuracyRing(s.white.accuracy, s.white.name, WhiteSide)
                AccuracyRing(s.black.accuracy, s.black.name, Color(0xFF7FB0FF))
            }
            Row(Modifier.fillMaxWidth()) {
                Text("", Modifier.weight(1f))
                Text("White", Modifier.width(56.dp), style = MaterialTheme.typography.labelMedium)
                Text("Black", Modifier.width(56.dp), style = MaterialTheme.typography.labelMedium)
            }
            MoveLabel.values().reversed().forEach { l ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(l.display, Modifier.weight(1f), color = LabelColors.of(l), style = MaterialTheme.typography.bodyMedium)
                    Text("${s.white.counts[l] ?: 0}", Modifier.width(56.dp))
                    Text("${s.black.counts[l] ?: 0}", Modifier.width(56.dp))
                }
            }
        }
        if (s.turningPoints.isNotEmpty()) {
            Section("Turning points") {
                s.turningPoints.forEach { t ->
                    Row(Modifier.fillMaxWidth().clickable { onPly(t.ply) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        val c = r.comments[t.ply]
                        SymbolBadge(t.symbol, c?.tone ?: app.chesslab.insight.Tone.BAD, Modifier.size(34.dp))
                        Column(Modifier.padding(start = 10.dp).weight(1f)) {
                            Text("${Commentary.moveNo(t.ply)}${t.san}", fontWeight = FontWeight.SemiBold)
                            Text(t.headline, style = MaterialTheme.typography.bodySmall)
                        }
                        Text("−${(t.swing * 100).toInt()}%", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
                    }
                }
                Muted("Tap a turning point to open it on the board. % = expected points lost.")
            }
        }
        s.phases.forEach { ph ->
            Section("${ph.phase.name.lowercase().replaceFirstChar { it.uppercase() }} · moves ${(ph.fromPly + 1) / 2}–${(ph.toPly + 1) / 2}") {
                Text(ph.text, style = MaterialTheme.typography.bodyMedium)
                ph.whiteAcc?.let { CompareBar("Accuracy", it.toInt(), (ph.blackAcc ?: 0.0).toInt()) }
            }
        }
        listOf(Side.WHITE to s.white, Side.BLACK to s.black).forEach { (c, side) ->
            val ls = s.lessons[c].orEmpty()
            if (ls.isNotEmpty()) Section("Lessons for ${side.name} (${if (c == Side.WHITE) "White" else "Black"})") {
                ls.forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp)) }
            }
        }
        if (s.themes.isNotEmpty()) {
            Section("Themes in this game") {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    s.themes.forEach { (m, n) -> Chip("${m.label} ×$n", MaterialTheme.colorScheme.secondary) }
                }
            }
        }
        if (u.game.analysisStatus != "DONE") Muted("Lessons and turning points are provisional until the analysis completes.")
    }
}

@Composable
private fun StatsTab(ready: ReportState.Ready?, u: GameUi) {
    val s = ready?.report?.story ?: run { Muted("Analyse the game to see statistics."); return }
    Section("Side by side") {
        Row(Modifier.fillMaxWidth()) {
            Text("", Modifier.weight(1f))
            Text("White", Modifier.width(72.dp), style = MaterialTheme.typography.labelMedium)
            Text("Black", Modifier.width(72.dp), style = MaterialTheme.typography.labelMedium)
        }
        fun cpl(c: String) = u.moveByPly.values.filter { it.playerColor == c }.mapNotNull { it.cpl }.takeIf { it.isNotEmpty() }?.average()
        fun time(c: Side) = ready.facts.filter { it.mover == c }.mapNotNull { it.moveTimeCs }.takeIf { it.isNotEmpty() }?.average()?.div(100)
        val rows = listOf(
            "Accuracy" to (f1(s.white.accuracy) to f1(s.black.accuracy)),
            "Avg expected-score loss" to (f3(s.white.avgLoss) to f3(s.black.avgLoss)),
            "Avg centipawn loss" to (f1(cpl("WHITE")) to f1(cpl("BLACK"))),
            "Moves" to ("${s.white.moves}" to "${s.black.moves}"),
            "Best accurate streak" to ("${s.white.bestStreak}" to "${s.black.bestStreak}"),
            "Peak winning chance" to (pct(s.white.peakWin, 0) to pct(s.black.peakWin, 0)),
            "Avg time per move (s)" to (f1(time(Side.WHITE)) to f1(time(Side.BLACK))),
        ) + GamePhase.values().map { ph -> "Accuracy – ${ph.name.lowercase()}" to (f1(s.white.phaseAccuracy[ph]) to f1(s.black.phaseAccuracy[ph])) }
        rows.forEach { (k, v) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Text(k, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                Text(v.first, Modifier.width(72.dp), style = MaterialTheme.typography.bodyMedium)
                Text(v.second, Modifier.width(72.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Muted("Chess Lab metrics (expected-score based, metric version ${app.chesslab.domain.MetricConfig().version}); not Lichess or Chess.com accuracy.")
    }
}
