package app.chesslab.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.chesslab.analysis.LiveAnalysis
import app.chesslab.data.CandidateLineEntity
import app.chesslab.data.MoveMetricsEntity
import app.chesslab.data.opponentName
import app.chesslab.domain.Candidate
import app.chesslab.domain.Color as ChessColor
import app.chesslab.domain.Metrics
import app.chesslab.domain.MetricConfig
import app.chesslab.domain.MoveAnalyzer
import app.chesslab.domain.MoveLabel
import app.chesslab.domain.Score
import app.chesslab.domain.ScoreKind
import app.chesslab.data.toDomain
import app.chesslab.engine.EngineStatus
import java.io.IOException

/** "+0.35", "-1.20", "+M3", "-M2" – always from White's perspective. */
fun scoreText(kind: String, value: Int, wdlW: Int?, wdlL: Int?): String = when (kind) {
    "MATE" -> {
        val sign = when {
            value > 0 -> "+"
            value < 0 -> "-"
            (wdlW ?: 0) > (wdlL ?: 0) -> "+"
            else -> "-"
        }
        "${sign}M${kotlin.math.abs(value)}"
    }
    else -> String.format(java.util.Locale.US, "%+.2f", value / 100.0)
}

private fun CandidateLineEntity.wdlText(): String =
    if (wdlW != null && wdlD != null && wdlL != null) "W ${wdlW / 10}% D ${wdlD / 10}% L ${wdlL / 10}%" else "no WDL"

private fun moveNumberText(ply: Int, san: String): String {
    val n = (ply + 1) / 2
    return if (ply % 2 == 1) "$n. $san" else "$n… $san"
}

@Composable
fun GameScreen(id: String, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as Application
    val vm: GameViewModel = viewModel(key = "game-$id", factory = viewModelFactory { initializer { GameViewModel(app, id) } })
    val ui by vm.ui.collectAsStateWithLifecycle()
    val derived by vm.derived.collectAsStateWithLifecycle()
    val ply by vm.ply.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val engine by vm.engineStatus.collectAsStateWithLifecycle()
    val loadError by vm.loadError.collectAsStateWithLifecycle()
    val uri = LocalUriHandler.current
    val ctx = LocalContext.current
    val cfg = remember { MetricConfig() }

    var pending by remember { mutableStateOf<String?>(null) }
    var saveMsg by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { u: Uri? ->
        val text = pending
        if (u != null && text != null) {
            saveMsg = try {
                ctx.contentResolver.openOutputStream(u)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                "Saved."
            } catch (e: IOException) {
                "Could not save: ${e.message}"
            }
        }
        pending = null
    }

    val u = ui
    if (u == null) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            TextButton(onClick = onBack) { Text("← Back") }
            Muted(loadError ?: "Loading game…")
        }
        return
    }
    val g = u.game
    val maxPly = u.plyCount
    val cur = ply.coerceIn(0, maxPly)
    val position = u.positions[cur]
    val flipped = g.userColor == "BLACK"
    val curCands = u.candsByPly[cur].orEmpty()
    val move = u.moveByPly[cur]
    val running = g.analysisStatus == "RUNNING" || progress?.gameId == g.gameId

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("← Games") }
                Column(Modifier.weight(1f)) {
                    Text("${g.white} vs ${g.black}", style = MaterialTheme.typography.titleMedium)
                    Muted("${g.result} · ${g.termination} · ${listOfNotNull(g.eco, g.openingName).joinToString(" ")}")
                }
                TextButton(onClick = { uri.openUri(g.lichessUrl) }) { Text("Lichess ↗") }
            }
        }
        item {
            ChessBoard(
                fen = position.fen, flipped = flipped, lastMoveUci = position.uci,
                bestMoveUci = curCands.firstOrNull()?.firstUci?.takeIf { it != "(none)" },
            )
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                OutlinedButton(onClick = { vm.select(0, maxPly) }) { Text("⏮") }
                OutlinedButton(onClick = { vm.select(cur - 1, maxPly) }) { Text("◀") }
                Text("$cur / $maxPly", Modifier.align(Alignment.CenterVertically))
                OutlinedButton(onClick = { vm.select(cur + 1, maxPly) }) { Text("▶") }
                OutlinedButton(onClick = { vm.select(maxPly, maxPly) }) { Text("⏭") }
            }
            Slider(value = cur.toFloat(), onValueChange = { vm.select(it.toInt(), maxPly) }, valueRange = 0f..maxPly.toFloat().coerceAtLeast(1f))
        }
        item { MoveInfo(g.userColor, cur, position.san, move, derived[cur]?.sharpnessA) }
        item {
            Section("Candidate moves – stored analysis of this position") {
                if (curCands.isEmpty()) Muted("Not analysed yet.") else CandidateList(curCands.map { c -> StoredLine(c) })
                val budgetNote = g.analysisBudgetKey?.let { "Budget/options: $it" }
                if (budgetNote != null) Muted(budgetNote)
                Muted("Scores are from White's perspective. MultiPV ranking is search output, not a policy prior.")
                val l = live
                OutlinedButton(
                    onClick = { vm.analyzeCurrentPosition(position.fen, cur) },
                    enabled = l !is LiveUi.Running && engine is EngineStatus.Ready,
                ) { Text(if (l is LiveUi.Running) "Analysing…" else "Analyse this position now") }
                when (l) {
                    is LiveUi.Busy -> Muted("Engine is busy with a game analysis. Try again when it finishes.")
                    is LiveUi.Error -> Text(l.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    is LiveUi.Result -> if (l.ply == cur) {
                        Muted("Live result · ${l.analysis.engineVersion} · depth ${l.analysis.depth} · ${l.analysis.nps / 1000} knps · ${l.analysis.budgetKey}")
                        CandidateList(l.analysis.candidates.mapIndexed { i, c -> LiveLine(c, l.analysis.sanLines.getOrNull(i).orEmpty()) })
                    }
                    else -> {}
                }
            }
        }
        item {
            Section("Game analysis") {
                val p = progress
                if (p != null && p.gameId == g.gameId) {
                    LinearProgressIndicator(progress = { if (p.total == 0) 0f else p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
                    Muted("${p.stage}: ${p.done}/${p.total}")
                    OutlinedButton(onClick = { vm.cancelAnalysis() }) { Text("Cancel") }
                } else {
                    KeyValue("Status", when (g.analysisStatus) { "DONE" -> "Complete"; "CANCELLED" -> "Partial (resumable)"; "FAILED" -> "Failed"; "RUNNING" -> "Running"; else -> "Not analysed" })
                    g.analysisError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    Button(onClick = { vm.analyzeGame() }, enabled = !running && engine is EngineStatus.Ready) {
                        Text(if (g.analysisStatus == "DONE") "Re-run analysis" else if (g.analysisStatus == "CANCELLED") "Resume analysis" else "Analyse full game")
                    }
                    Muted("Analysed positions: ${u.analysedPositions}/${u.positions.size}")
                }
            }
        }
        item { GameCharts(u, derived, cur) { vm.select(it, maxPly) } }
        item { GameSummary(u, cfg) }
        item {
            val critical = MoveAnalyzer.criticalMoments(u.moveByPly.values.filter { it.playerColor == g.userColor }.sortedBy { it.ply }.map { it.toDomain() }, cfg)
            Section("Critical moments (your moves)") {
                if (critical.isEmpty()) Muted(if (u.moveByPly.isEmpty()) "Analyse the game to find them." else "No mistakes, blunders or missed only-moves at current thresholds.")
                critical.take(10).forEach { m ->
                    val mm = u.moveByPly[m.ply]
                    Row(Modifier.fillMaxWidth().clickable { vm.select(m.ply, maxPly) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(moveNumberText(m.ply, mm?.playedSan.orEmpty()), Modifier.weight(1f))
                        Text("${m.label.display} · loss ${f3(m.lossEs)}${mm?.bestSan?.let { " · best $it" } ?: ""}", color = LabelColors.of(m.label), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item { MoveList(u, cur) { vm.select(it, maxPly) } }
        item {
            Section("Export") {
                val enabled = u.moveByPly.isNotEmpty()
                if (!enabled) Muted("Analyse the game first so exports contain stored analysis.")
                val base = "chesslab-${g.gameId}"
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = enabled, onClick = { pending = vm.exportPgn(u); launcher.launch("$base.pgn") }) { Text("PGN") }
                    OutlinedButton(enabled = enabled, onClick = { pending = vm.exportCsv(u); launcher.launch("$base.csv") }) { Text("CSV") }
                    OutlinedButton(enabled = enabled, onClick = { pending = vm.exportReport(u); launcher.launch("$base-report.md") }) { Text("Report") }
                }
                saveMsg?.let { Muted(it) }
                Muted("Exports contain games and analysis only – never your token.")
            }
            Box(Modifier.padding(bottom = 32.dp))
        }
    }
}

@Composable
private fun MoveInfo(userColor: String, ply: Int, san: String?, m: MoveMetricsEntity?, sharpnessHere: Double?) {
    Section(if (ply == 0) "Start position" else "Move ${moveNumberText(ply, san.orEmpty())}") {
        if (ply == 0) { Muted("Use ▶ to step through the game."); return@Section }
        if (m == null) { Muted("No analysis for this move yet."); return@Section }
        val label = MoveLabel.valueOf(m.label)
        val mine = m.playerColor == userColor
        Text("${label.display}${if (mine) "" else " (opponent)"}", color = LabelColors.of(label), style = MaterialTheme.typography.titleSmall)
        KeyValue("Expected-score loss", f3(m.lossEs))
        KeyValue("Move accuracy", f1(m.accuracy))
        KeyValue("CPL", if (m.cpl == null) (if (m.isMateTransition) "n/a (mate)" else "–") else f1(m.cpl))
        KeyValue("Best move", m.bestSan ?: m.bestUci)
        m.playedRank?.let { KeyValue("Played move's MultiPV rank", "#$it") }
        KeyValue("Sharpness proxy before → after", "${f1(m.sharpnessBefore)} → ${f1(m.sharpnessAfter)}")
        KeyValue("ΔSharpness", if (m.deltaSharpness == null) "n/a" else String.format(java.util.Locale.US, "%+.1f", m.deltaSharpness))
        KeyValue("Top-two gap before", f3(m.topTwoGapBefore))
        KeyValue("Phase", m.phase.lowercase().replaceFirstChar { it.uppercase() })
        m.moveTimeCs?.let { KeyValue("Time spent", String.format(java.util.Locale.US, "%.1fs", it / 100.0)) }
        m.clockRemainingCs?.let { KeyValue("Clock remaining", String.format(java.util.Locale.US, "%.0fs", it / 100.0) + if (m.timeTrouble) " (time trouble)" else "") }
        KeyValue("Expected score source", if (m.esSource == "WDL") "native engine WDL" else "logistic approximation")
        if (m.rechecked) Muted("Re-checked at a deeper search because it looked like a mistake/blunder.")
    }
}

private interface Line { val rank: Int; val scoreLabel: String; val wdl: String; val depthInfo: String; val moves: String; val es: String }

private class StoredLine(c: CandidateLineEntity) : Line {
    override val rank = c.rank
    override val scoreLabel = scoreText(c.scoreKind, c.scoreValue, c.wdlW, c.wdlL)
    override val wdl = c.wdlText()
    override val depthInfo = "d${c.depth}/${c.selDepth} · ${compact(c.nodes)} nodes"
    override val moves = (c.pvSan ?: c.firstSan ?: c.firstUci)
    override val es = f3(Metrics.expectedScore(c.toDomain(), ChessColor.WHITE, MetricConfig()).value)
}

private class LiveLine(c: Candidate, san: List<String>) : Line {
    override val rank = c.rank
    override val scoreLabel = scoreText(c.whiteScore.kind.name, c.whiteScore.value, c.whiteWdl?.w, c.whiteWdl?.l)
    override val wdl = c.whiteWdl?.let { "W ${it.w / 10}% D ${it.d / 10}% L ${it.l / 10}%" } ?: "no WDL"
    override val depthInfo = "d${c.depth}/${c.selDepth} · ${compact(c.nodes)} nodes"
    override val moves = san.joinToString(" ").ifEmpty { c.uci }
    override val es = f3(Metrics.expectedScore(c, ChessColor.WHITE, MetricConfig()).value)
}

private fun compact(n: Long): String = when {
    n >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", n / 1e6)
    n >= 1_000 -> "${n / 1000}k"
    else -> n.toString()
}

@Composable
private fun CandidateList(lines: List<Line>) {
    lines.forEach { l ->
        Column(Modifier.padding(vertical = 4.dp)) {
            Row {
                Text("#${l.rank}  ${l.scoreLabel}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text("ES(W) ${l.es}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(l.moves, style = MaterialTheme.typography.bodyMedium)
            Muted("${l.wdl} · ${l.depthInfo}")
        }
    }
}

@Composable
private fun GameCharts(u: GameUi, derived: Map<Int, app.chesslab.data.DerivedMetricsEntity>, cur: Int, onPly: (Int) -> Unit) {
    val n = u.plyCount
    val g = u.game
    val eval = ArrayList<Double?>(); val mates = ArrayList<Boolean>()
    for (p in 0..n) {
        val c = u.candsByPly[p]?.firstOrNull()
        if (c == null) { eval += null; mates += false; continue }
        if (c.scoreKind == "MATE") {
            val whiteWins = c.scoreValue > 0 || (c.scoreValue == 0 && (c.wdlW ?: 0) > (c.wdlL ?: 0))
            eval += if (whiteWins) 6.0 else -6.0; mates += true
        } else { eval += (c.scoreValue / 100.0).coerceIn(-6.0, 6.0); mates += false }
    }
    val es = (0..n).map { derived[it]?.esWhite }
    val sharp = (0..n).map { derived[it]?.sharpnessA }
    val delta = (1..n).map { u.moveByPly[it]?.deltaSharpness }
    val any = u.candsByPly.isNotEmpty()

    Section("Charts") {
        if (!any) Muted("Charts appear after analysis. Missing data is shown as gaps, never as zero.")
        LineChart(
            "Evaluation", "Pawns, White's perspective, clipped to ±6. Ringed points are mate scores. Tap or drag to jump to a move. ${eval.count { it != null }}/${n + 1} positions.",
            listOf(Series("Eval", Color(0xFF7FB0FF), eval, mates)), cur, onPly, yMin = -6.0, yMax = 6.0, zeroLine = true,
        )
        LineChart(
            "Expected score (White)", "ES = W + 0.5·D from native WDL, White's perspective (0–1).",
            listOf(Series("ES", Color(0xFF5BD18B), es)), cur, onPly, yMin = 0.0, yMax = 1.0,
        )
        LineChart(
            "Sharpness proxy A", "100 × stdev of candidate expected scores (MultiPV ${g.analysisBudgetKey?.substringAfter("mpv")?.substringBefore('/') ?: "?"}). A proxy, not LCZero Live's sharpness.",
            listOf(Series("Sharpness", Color(0xFFE07A5F), sharp)), cur, onPly,
        )
        BarChart(
            "ΔSharpness per move", "Positive (orange) = move increased measured sharpness; negative (blue) = reduced. Gaps = not comparable (different budget or MultiPV < 2).",
            delta, if (cur >= 1) cur - 1 else null, { onPly(it + 1) },
        )
        val clocks = clockSeries(u)
        if (clocks != null) {
            LineChart(
                "Clock remaining", "Seconds on the clock after each of the player's moves (x = move number).",
                clocks, ((cur + 1) / 2 - 1).takeIf { it >= 0 }, { onPly(it * 2 + 1) },
            )
        } else Muted("No clock data for this game.")
    }
}

private fun clockSeries(u: GameUi): List<Series>? {
    val ps = u.positions.filter { it.ply > 0 }
    if (ps.none { it.clockAfterCs != null }) return null
    val white = ps.filter { it.ply % 2 == 1 }.map { it.clockAfterCs?.let { c -> c / 100.0 } }
    val black = ps.filter { it.ply % 2 == 0 }.map { it.clockAfterCs?.let { c -> c / 100.0 } }
    val len = maxOf(white.size, black.size)
    fun pad(l: List<Double?>) = l + List(len - l.size) { null }
    return listOf(Series("White", Color(0xFFEDEDED), pad(white)), Series("Black", Color(0xFF7FB0FF), pad(black)))
}

@Composable
private fun GameSummary(u: GameUi, cfg: MetricConfig) {
    val mine = u.userMoves
    Section("Summary – your moves") {
        if (mine.isEmpty()) { Muted("Not analysed yet."); return@Section }
        val dm = mine.map { it.toDomain() }
        val counts = MoveLabel.values().associateWith { l -> dm.count { it.label == l } }
        val acc = dm.map { it.accuracy }
        KeyValue("Moves analysed", mine.size.toString())
        KeyValue("Game accuracy (mean move accuracy)", f1(acc.average()))
        KeyValue("Median move accuracy", f1(acc.sorted().let { if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }))
        KeyValue("Avg expected-score loss", f3(dm.map { it.lossEs }.average()))
        val cpls = dm.mapNotNull { it.cpl }
        KeyValue("Avg CPL (${cpls.size} comparable moves)", if (cpls.isEmpty()) "–" else f1(cpls.average()))
        KeyValue("Moves within 0.01 ES loss", pct(dm.count { it.lossEs <= 0.01 }.toDouble() / dm.size))
        counts.forEach { (l, c) -> KeyValue(l.display, c.toString(), LabelColors.of(l)) }
        val deltas = dm.mapNotNull { it.deltaSharpness }
        if (deltas.isNotEmpty()) {
            KeyValue("Sharpness created / reduced (moves)", "${deltas.count { it > cfg.sharpnessDeltaThreshold }} / ${deltas.count { it < -cfg.sharpnessDeltaThreshold }} of ${deltas.size}")
            KeyValue("Net sharpness change per move", f2(deltas.average()))
        }
        Muted("Chess Lab accuracy (not Lichess accuracy). Metric version ${cfg.version}. Lichess accuracy: ${u.game.lichessAccuracy ?: "not provided"}.")
        val wdlShare = dm.count { it.esSource.name == "WDL" }.toDouble() / dm.size
        if (wdlShare < 1.0) Muted("${pct(1 - wdlShare, 0)} of moves use a logistic approximation instead of native WDL.")
    }
}

@Composable
private fun MoveList(u: GameUi, cur: Int, onPly: (Int) -> Unit) {
    Section("Moves") {
        val rows = (u.plyCount + 1) / 2
        for (i in 0 until rows) {
            val wp = 2 * i + 1
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}.", Modifier.padding(end = 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                for (p in listOf(wp, wp + 1)) {
                    if (p > u.plyCount) { Box(Modifier.weight(1f)); continue }
                    val m = u.moveByPly[p]
                    val selected = p == cur
                    Row(
                        Modifier.weight(1f).padding(2.dp)
                            .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent, RoundedCornerShape(6.dp))
                            .clickable { onPly(p) }.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(u.positions[p].san.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        if (m != null) Text("●", color = LabelColors.of(m.label), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        Muted("● colour = move label (green best/excellent → red blunder).")
    }
}
