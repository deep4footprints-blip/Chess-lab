package app.chesslab.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chesslab.data.GameEntity
import app.chesslab.data.opponentName
import app.chesslab.data.opponentRating
import app.chesslab.data.userScore
import app.chesslab.engine.EngineStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun GamesScreen(vm: MainViewModel) {
    val games by vm.filteredGames.collectAsStateWithLifecycle()
    val all by vm.allGames.collectAsStateWithLifecycle()
    val filters by vm.filters.collectAsStateWithLifecycle()
    val importUi by vm.importUi.collectAsStateWithLifecycle()
    val progress by vm.analysisProgress.collectAsStateWithLifecycle()
    val analysisError by vm.analysisError.collectAsStateWithLifecycle()
    val engine by vm.engineStatus.collectAsStateWithLifecycle()
    val username by vm.username.collectAsStateWithLifecycle()
    var showImport by remember { mutableStateOf(false) }
    val unanalysed = games.filter { it.analysisStatus != "DONE" }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            Column(Modifier.padding(top = 16.dp)) {
                Text("Games", style = MaterialTheme.typography.headlineSmall)
                Muted("${username ?: ""} · ${all.size} stored · ${all.count { it.analysisStatus == "DONE" }} analysed")
            }
        }
        item {
            Section("Import") {
                when (val s = importUi) {
                    is ImportUi.Running -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Muted(s.message)
                        OutlinedButton(onClick = { vm.cancelImport() }) { Text("Cancel import") }
                    }
                    is ImportUi.Done -> { Muted("Last import: ${s.summary}"); Button(onClick = { showImport = true }) { Text("Import games") } }
                    is ImportUi.Failed -> {
                        Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        Button(onClick = { showImport = true }) { Text("Try again") }
                    }
                    ImportUi.Idle -> Button(onClick = { showImport = true }) { Text("Import games from Lichess") }
                }
            }
        }
        item {
            Section("Analysis") {
                val e = engine
                if (e is EngineStatus.Failed) Text("Engine unavailable: ${e.message}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                val p = progress
                if (p != null) {
                    LinearProgressIndicator(progress = { if (p.total == 0) 0f else p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
                    Muted("${p.stage}: ${p.done}/${p.total} positions (game ${p.gameId})")
                    OutlinedButton(onClick = { vm.cancelAnalysis() }) { Text("Cancel analysis") }
                } else {
                    Button(onClick = { vm.analyze(unanalysed.map { it.gameId }) }, enabled = unanalysed.isNotEmpty() && e is EngineStatus.Ready) {
                        Text("Analyse ${unanalysed.size} shown game${if (unanalysed.size == 1) "" else "s"}")
                    }
                    analysisError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        item { FilterPanel(filters) { vm.setFilters(it) } }
        if (games.isEmpty()) {
            item { Muted("No games match. Import games or relax the filters.", Modifier.padding(vertical = 24.dp)) }
        }
        items(games, key = { it.gameId }) { g -> GameRow(g) { vm.navigate(Route.Report(g.gameId)) } }
        item { Muted("", Modifier.padding(bottom = 24.dp)) }
    }

    if (showImport) ImportDialog(onDismiss = { showImport = false }) { max, days -> showImport = false; vm.importGames(max, days) }
}

@Composable
private fun FilterPanel(f: GameFilters, onChange: (GameFilters) -> Unit) {
    Section("Filters (also apply to Insights)") {
        ChipRow("Colour", listOf("All" to null, "White" to "WHITE", "Black" to "BLACK"), f.color) { onChange(f.copy(color = it)) }
        ChipRow("Type", listOf("All" to null, "Rated" to true, "Casual" to false), f.rated) { onChange(f.copy(rated = it)) }
        ChipRow("Time control", listOf("All" to null, "Bullet" to "bullet", "Blitz" to "blitz", "Rapid" to "rapid", "Classical" to "classical"), f.speed) { onChange(f.copy(speed = it)) }
        ChipRow("Result", listOf("All" to null, "Win" to "W", "Draw" to "D", "Loss" to "L"), f.result) { onChange(f.copy(result = it)) }
        ChipRow("Date", listOf("All" to null, "30 days" to 30, "90 days" to 90, "1 year" to 365), f.sinceDays) { onChange(f.copy(sinceDays = it)) }
        OutlinedTextField(
            value = f.query, onValueChange = { onChange(f.copy(query = it)) }, singleLine = true,
            label = { Text("Opponent, opening or ECO") }, modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ImportDialog(onDismiss: () -> Unit, onStart: (Int, Int?) -> Unit) {
    var max by remember { mutableStateOf(100) }
    var days by remember { mutableStateOf<Int?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import from Lichess") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChipRow("How many (newest first)", listOf("50" to 50, "100" to 100, "300" to 300, "1000" to 1000), max) { max = it }
                ChipRow("Period", listOf("All time" to null, "30 days" to 30, "90 days" to 90, "1 year" to 365), days) { days = it }
                Muted("Games already stored are never duplicated or re-analysed. Only standard chess is supported; other variants are skipped.")
            }
        },
        confirmButton = { TextButton(onClick = { onStart(max, days) }) { Text("Import") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun GameRow(g: GameEntity, onClick: () -> Unit) {
    val date = remember(g.playedAtUtc) { SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(g.playedAtUtc)) }
    val score = g.userScore()
    val (resText, resColor) = when (score) {
        1.0 -> "Won" to Color(0xFF5BD18B)
        0.0 -> "Lost" to Color(0xFFF0564A)
        0.5 -> "Draw" to Color(0xFFB4B6BD)
        else -> "—" to Color(0xFFB4B6BD)
    }
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${if (g.userColor == "WHITE") "♔" else "♚"}  vs ${g.opponentName()}${g.opponentRating()?.let { " ($it)" } ?: ""}", style = MaterialTheme.typography.titleSmall)
                Muted(listOfNotNull(g.eco, g.openingName?.substringBefore(':')).joinToString(" ").ifEmpty { "Opening unknown" })
                Muted("$date · ${g.speed}${g.initialSec?.let { " ${it / 60}+${g.incrementSec ?: 0}" } ?: ""} · ${if (g.rated) "rated" else "casual"}")
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(resText, color = resColor, style = MaterialTheme.typography.titleSmall)
                val (st, col) = when (g.analysisStatus) {
                    "DONE" -> "analysed ✓" to Color(0xFF5BD18B)
                    "RUNNING" -> "analysing…" to Color(0xFF7FB0FF)
                    "FAILED" -> "failed" to Color(0xFFF0564A)
                    "CANCELLED" -> "partial" to Color(0xFFE8C14A)
                    else -> "not analysed" to Color(0xFF777B85)
                }
                Text(st, color = col, style = MaterialTheme.typography.labelSmall)
                g.lichessAccuracy?.let { Muted("Lichess acc. $it") }
            }
        }
    }
}
