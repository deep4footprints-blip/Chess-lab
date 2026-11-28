package app.chesslab.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.chesslab.data.DerivedMetricsEntity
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

/** Board height as a share of the screen in portrait (S / M / L). */
private val BOARD_SHARES = listOf(0.33f, 0.42f, 0.52f)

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
    val book by vm.book.collectAsStateWithLifecycle()
    val bookNote by vm.bookNote.collectAsStateWithLifecycle()
    val uri = LocalUriHandler.current

    var tab by remember { mutableIntStateOf(0) }
    var flipped by remember { mutableStateOf<Boolean?>(null) }
    var preview by remember { mutableStateOf<LinePreview?>(null) }
    var startApplied by remember { mutableStateOf(false) }
    var sizeIdx by rememberSaveable { mutableIntStateOf(1) }

    val u = ui
    val state by produceState<ReportState>(ReportState.Loading, u?.analysedPositions, u?.moveByPly?.size, derived.size, u?.plyCount, book.size) {
        val uu = u ?: return@produceState
        value = withContext(Dispatchers.Default) {
            try {
                val facts = buildFacts(uu, derived, book)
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
    fun step(delta: Int) {
        val pv = preview
        if (pv != null) preview = pv.copy(step = (pv.step + delta).coerceIn(0, pv.moves.size)) else go(cur + delta)
    }
    val onPreview: (String, String, List<String>, List<String>) -> Unit = { title, fen, moves, san -> preview = LinePreview(title, fen, moves, san, 1) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val landscape = maxWidth > maxHeight
        val screenH = maxHeight
        val screenW = maxWidth
        Column(Modifier.fillMaxSize()) {
            // Compact header
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 4.dp)) {
                TextButton(onClick = onBack) { Text("←") }
                Column(Modifier.weight(1f)) {
                    Text(
                        "${g.white}${g.whiteRating?.let { " ($it)" } ?: ""} vs ${g.black}${g.blackRating?.let { " ($it)" } ?: ""}",
                        style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${g.result} · ${listOfNotNull(g.eco, g.openingName).joinToString(" ").ifEmpty { g.speed }}",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (tab == 0 && !landscape) TextButton(onClick = { sizeIdx = (sizeIdx + 1) % BOARD_SHARES.size }) { Text(listOf("S", "M", "L")[sizeIdx]) }
                TextButton(onClick = { flipped = !isFlipped }) { Text("⇅") }
                if (g.lichessUrl.startsWith("http")) TextButton(onClick = { uri.openUri(g.lichessUrl) }) { Text("↗") }
            }
            TabRow(selectedTabIndex = tab) {
                listOf("Moves", "Story", "Stats").forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) }
            }

            if (tab == 0) {
                val board: @Composable (Dp) -> Unit = { size ->
                    Box(
                        Modifier.pointerInput(preview, cur) {
                            // Tap the left half to go back, the right half to go forward.
                            detectTapGestures { o -> step(if (o.x < this.size.width / 2f) -1 else 1) }
                        },
                    ) { BoardWithEval(u, derived, cur, isFlipped, comment, preview, size) }
                }
                val controls: @Composable () -> Unit = {
                    NavRow(preview, cur, u, maxPly, onStep = { step(it) }, onGo = { go(it) }, onClosePreview = { preview = null })
                }
                val feed: LazyListScope.() -> Unit = {
                    item { AnalysisStatusCard(vm, u, running, engine is EngineStatus.Ready) }
                    if (state is ReportState.Failed) item { Text((state as ReportState.Failed).message, color = MaterialTheme.colorScheme.error) }
                    item {
                        if (cur == 0) {
                            Section("Start") {
                                Muted("Tap the right side of the board (or ▶) to step forward, the left side to step back. Key moments get a full note; routine moves a single line.")
                                bookNote?.let { Muted(it) }
                                ready?.report?.story?.overview?.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                            }
                        } else if (comment != null && facts != null) {
                            MoveCard(comment, facts, onPreview)
                            StrategyCard(comment)
                        } else Muted("Preparing commentary…", Modifier.padding(vertical = 12.dp))
                    }
                    item {
                        Text("Winning chances", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                        WinChart(
                            es = (0..maxPly).map { derived[it]?.esWhite }, markers = markerMap(ready?.report),
                            selected = cur, onSelect = { go(it) }, modifier = Modifier.padding(vertical = 6.dp), height = 90.dp,
                        )
                    }
                    item { Spacer(Modifier.height(32.dp)) }
                }

                if (landscape) {
                    val boardSize = min(screenH - 140.dp, screenW * 0.5f)
                    Row(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
                        Column(Modifier.width(boardSize + 24.dp)) {
                            board(boardSize)
                            controls()
                        }
                        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 8.dp)) {
                            MoveStrip(u, ready?.report, cur) { go(it) }
                            LazyColumn(Modifier.weight(1f)) { feed() }
                        }
                    }
                } else {
                    val boardSize = min(screenW - 28.dp, screenH * BOARD_SHARES[sizeIdx])
                    Column(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { board(boardSize) }
                        controls()
                        MoveStrip(u, ready?.report, cur) { go(it) }
                        LazyColumn(Modifier.weight(1f)) { feed() }
                    }
                }
            } else {
                LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    item { AnalysisStatusCard(vm, u, running, engine is EngineStatus.Ready) }
                    if (tab == 1) item { StoryTab(ready?.report, u) { p -> tab = 0; go(p) } }
                    else item {
                        StatsTab(ready, u)
                        GameCharts(u, derived, cur) { go(it) }
                        OutlinedButton(onClick = onRaw, modifier = Modifier.fillMaxWidth()) { Text("Engine details, candidate lines and export") }
                    }
                    item { Spacer(Modifier.height(40.dp)) }
                }
            }
        }
    }
}

private fun markerMap(r: GameReport?): Map<Int, Pair<Color, Boolean>> {
    if (r == null) return emptyMap()
    return r.comments.values.mapNotNull { c ->
        when (c.symbol) {
            "??", "?" -> c.ply to (toneColor(c.tone) to true)
            "?!" -> c.ply to (toneColor(c.tone) to false)
            "!!" -> c.ply to (Color(0xFF26C2E0) to true)
            else -> null
        }
    }.toMap()
}

@Composable
private fun NavRow(preview: LinePreview?, cur: Int, u: GameUi, maxPly: Int, onStep: (Int) -> Unit, onGo: (Int) -> Unit, onClosePreview: () -> Unit) {
    if (preview != null) {
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onStep(-1) }) { Text("◀") }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${preview.title} · ${preview.step}/${preview.moves.size}", style = MaterialTheme.typography.labelLarge)
                Text(
                    if (preview.step == 0) "start" else preview.sanMoves.take(preview.step).joinToString(" "),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = { onStep(1) }) { Text("▶") }
            TextButton(onClick = onClosePreview) { Text("Back to game") }
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { onGo(0) }) { Text("⏮") }
            TextButton(onClick = { onStep(-1) }) { Text("◀") }
            Text(
                if (cur == 0) "Start" else "${Commentary.moveNo(cur)}${u.positions[cur].san.orEmpty()}",
                fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium,
            )
            TextButton(onClick = { onStep(1) }) { Text("▶") }
            TextButton(onClick = { onGo(maxPly) }) { Text("⏭") }
        }
    }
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
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            LinearProgressIndicator(progress = { if (p.total == 0) 0f else p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Muted("Stockfish: ${p.done}/${p.total}${eta?.let { " · ~${if (it >= 60) "${it / 60}m ${it % 60}s" else "${it}s"} left" } ?: ""} · commentary fills in as it goes", Modifier.weight(1f))
                TextButton(onClick = { vm.cancelAnalysis() }) { Text("Stop") }
            }
        }
        return
    }
    t0 = null
    if (!running && u.game.analysisStatus != "DONE") {
        Section(if (u.game.analysisStatus == "CANCELLED") "Analysis paused" else "Not analysed yet") {
            u.game.analysisError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Button(onClick = { vm.analyzeGameNow() }, enabled = engineReady, modifier = Modifier.fillMaxWidth()) {
                Text(if (u.game.analysisStatus == "CANCELLED") "Resume analysis" else "Analyse this game")
            }
            if (!engineReady) Muted("Engine not ready – see the Engine tab.")
        }
    }
}

@Composable
private fun BoardWithEval(
    u: GameUi, derived: Map<Int, DerivedMetricsEntity>, cur: Int, flipped: Boolean,
    c: MoveComment?, preview: LinePreview?, boardSize: Dp,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        EvalBar(derived[cur]?.esWhite, flipped, Modifier.height(boardSize))
        if (preview != null) {
            var p = Pos.fromFen(preview.startFen)
            var last: String? = null
            for (m in preview.moves.take(preview.step)) { p = p.play(m) ?: break; last = m }
            val next = preview.moves.getOrNull(preview.step)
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
            val marks = c?.marks.orEmpty().map { m -> BoardMark(m.square, if (m.kind == MarkKind.HANGING) THREAT_RED else BEST_GREEN) }
            ChessBoard(
                fen = pos.fen, flipped = flipped, lastMoveUci = pos.uci, bestMoveUci = null, modifier = Modifier.size(boardSize),
                arrows = arrows, marks = marks,
                lastMoveColor = if (label != null) LabelColors.of(label).copy(alpha = 0.55f) else Color(0x66F2D544),
            )
        }
    }
}

private fun arrowFor(uci: String, color: Color): BoardArrow? = runCatching {
    BoardArrow(Pos.index(uci.substring(0, 2)), Pos.index(uci.substring(2, 4)), color)
}.getOrNull()

@Composable
private fun MoveStrip(u: GameUi, r: GameReport?, cur: Int, onPly: (Int) -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(cur) { if (cur > 0) state.animateScrollToItem((cur - 3).coerceAtLeast(0)) }
    LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        itemsIndexed((1..u.plyCount).toList()) { _, p ->
            val c = r?.comments?.get(p)
            val selected = p == cur
            val col = c?.let { toneColor(it.tone) } ?: MaterialTheme.colorScheme.outline
            Row(
                Modifier
                    .background(if (selected) col.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                    .clickable { onPly(p) }.padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${Commentary.moveNo(p)}${u.positions[p].san.orEmpty()}", style = MaterialTheme.typography.labelLarge)
                Text(" ${c?.symbol ?: ""}", color = col, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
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
private fun SubHeading(text: String, color: Color = MaterialTheme.colorScheme.primary) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = color, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
}

@Composable
private fun Para(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp))
}

@Composable
private fun Bullet(text: String) {
    Row(Modifier.padding(vertical = 2.dp)) {
        Text("•", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(14.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun MoveCard(c: MoveComment, f: MoveFacts, onPreview: (String, String, List<String>, List<String>) -> Unit) {
    Section(if (c.isKey) "Key moment" else "Move") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SymbolBadge(c.symbol, c.tone)
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text("${Commentary.moveNo(f.ply)}${f.san}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(c.headline, style = MaterialTheme.typography.titleSmall, color = toneColor(c.tone))
            }
        }
        Spacer(Modifier.height(6.dp))
        c.annotation.forEach { Para(it) }
        c.principle?.let { PrincipleBox(it) }
        if (c.opponent.isNotEmpty()) {
            SubHeading("Their idea", THREAT_RED)
            c.opponent.forEach { Para(it) }
        }
        c.context?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(top = 4.dp)) }
        if (c.motifs.isNotEmpty() && c.isKey) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                c.motifs.forEach { Chip(it.label, MaterialTheme.colorScheme.secondary) }
            }
        }
        if ((c.bestLine != null && c.bestLineUci.isNotEmpty()) || (c.replyLine != null && c.replyLineUci.isNotEmpty())) {
            SubHeading("Lines – tap to play them on the board")
            if (c.bestLine != null && c.bestLineUci.isNotEmpty()) {
                LineRow("Best", c.bestLine, BEST_GREEN) { onPreview("Best line", f.fenBefore, c.bestLineUci, sanOnly(c.bestLine)) }
            }
            if (c.replyLine != null && c.replyLineUci.isNotEmpty()) {
                LineRow("Reply", c.replyLine, THREAT_RED) { onPreview("Their best reply", f.fenAfter, c.replyLineUci, sanOnly(c.replyLine)) }
            }
        }
        c.engineNote?.let { Muted(it) }
    }
}

@Composable
private fun PrincipleBox(text: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)).padding(10.dp),
    ) {
        Text("♟", color = MaterialTheme.colorScheme.secondary, modifier = Modifier.width(22.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
    }
}

private fun sanOnly(numbered: String): List<String> = numbered.split(' ').filter { it.isNotBlank() && !it.endsWith(".") && !it.endsWith("…") }

@Composable
private fun LineRow(label: String, line: String, color: Color, onPlay: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).clickable { onPlay() }, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = color, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(52.dp))
        Text(line, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text("▶", color = color)
    }
}

@Composable
private fun StrategyCard(c: MoveComment) {
    Section("Strategic picture") {
        c.structureName?.let { name ->
            Text(name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)
            c.structureSummary?.let { Para(it) }
        }
        c.picture.forEach { Para(it) }
        if (c.structure.isNotEmpty()) {
            SubHeading("Pawn structure & weak squares")
            c.structure.forEach { Bullet(it) }
        }
        if (c.pieces.isNotEmpty()) {
            SubHeading("Pieces")
            c.pieces.forEach { Bullet(it) }
        }
        if (c.plans.isNotEmpty()) {
            SubHeading("Plans")
            c.plans.forEach { Bullet(it) }
        }
        val w = c.features.white; val b = c.features.black
        SubHeading("White vs Black")
        CompareBar("Material", w.material, b.material)
        CompareBar("King safety", w.kingSafety, b.kingSafety)
        CompareBar("Piece activity", w.mobility, b.mobility)
        CompareBar("Centre control", w.center, b.center)
        CompareBar("Space", w.space, b.space)
        Muted("Heuristic indicators that explain the position – the engine's evaluation is what decides.")
    }
}

@Composable
private fun StoryTab(r: GameReport?, u: GameUi, onPly: (Int) -> Unit) {
    if (r == null) { Muted("Building the story…"); return }
    val s = r.story
    Column(Modifier.padding(top = 8.dp)) {
        Text(s.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        if (s.analysedMoves < s.totalMoves) Muted("Based on ${s.analysedMoves} of ${s.totalMoves} analysed moves – it updates as analysis continues.")
        Spacer(Modifier.height(6.dp))
        s.overview.forEach { Para(it) }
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
                Para(ph.text)
                ph.whiteAcc?.let { CompareBar("Accuracy", it.toInt(), (ph.blackAcc ?: 0.0).toInt()) }
            }
        }
        listOf(Side.WHITE to s.white, Side.BLACK to s.black).forEach { (c, side) ->
            val ls = s.lessons[c].orEmpty()
            if (ls.isNotEmpty()) Section("Lessons for ${side.name} (${if (c == Side.WHITE) "White" else "Black"})") {
                ls.forEach { Bullet(it) }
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
