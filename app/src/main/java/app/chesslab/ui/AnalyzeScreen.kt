package app.chesslab.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chesslab.data.SpeedPreset
import app.chesslab.engine.EngineStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AnalyzeScreen(vm: MainViewModel) {
    var text by rememberSaveable { mutableStateOf("") }
    val linkUi by vm.linkUi.collectAsStateWithLifecycle()
    val settings by vm.engineSettings.collectAsStateWithLifecycle()
    val engine by vm.engineStatus.collectAsStateWithLifecycle()
    val games by vm.allGames.collectAsStateWithLifecycle()
    val progress by vm.analysisProgress.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val loading = linkUi is LinkUi.Loading
    val recent = games.sortedByDescending { it.importedAtUtc }.take(15)

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            Column(Modifier.padding(top = 16.dp)) {
                Text("Analyse a game", style = MaterialTheme.typography.headlineSmall)
                Muted("Paste a Lichess or Chess.com game link (or a PGN). Chess Lab fetches that one game, runs Stockfish on this phone and explains every move.")
            }
        }
        item {
            Section("Game link or PGN") {
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    placeholder = { Text("https://lichess.org/abcd1234") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp, max = 200.dp),
                    maxLines = 8,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { clipboard.getText()?.text?.let { text = it } }) { Text("Paste") }
                    Button(onClick = { vm.analyzeLink(text) }, enabled = text.isNotBlank() && !loading, modifier = Modifier.weight(1f)) {
                        if (loading) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(16.dp), strokeWidth = 2.dp)
                        Text(if (loading) "Fetching…" else "Analyse")
                    }
                }
                when (val l = linkUi) {
                    is LinkUi.Loading -> Muted(l.message)
                    is LinkUi.Failed -> Text(l.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    else -> {}
                }
                Muted("Tip: in the Lichess or Chess.com app use Share → Chess Lab to open a game here directly.")
            }
        }
        item {
            Section("Speed") {
                ChipRow<SpeedPreset?>("Time Stockfish spends per position", SpeedPreset.values().map { it.label to it }, settings.preset()) { p ->
                    if (p != null) vm.updateEngineSettings(settings.withPreset(p))
                }
                Muted(settings.preset()?.let { "${it.note} for a 40-move game · ${it.movetimeMs} ms per position · ${settings.threads} threads" } ?: "Custom settings (Engine tab)")
                val e = engine
                if (e is EngineStatus.Failed) Text("Engine unavailable: ${e.message}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
        progress?.let { p ->
            item {
                Section("Analysing now") {
                    LinearProgressIndicator(progress = { if (p.total == 0) 0f else p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
                    val g = games.firstOrNull { it.gameId == p.gameId }
                    Row(Modifier.fillMaxWidth().clickable { vm.openReport(p.gameId) }, verticalAlignment = Alignment.CenterVertically) {
                        Muted("${g?.let { "${it.white} – ${it.black}" } ?: p.gameId} · ${p.done}/${p.total}", Modifier.weight(1f))
                        Text("Open ›", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        if (recent.isNotEmpty()) item { Text("Recent", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
        items(recent, key = { it.gameId }) { g ->
            Row(Modifier.fillMaxWidth().clickable { vm.openReport(g.gameId) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${g.white} – ${g.black}", style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                    Muted("${g.result} · ${g.speed} · ${SimpleDateFormat("d MMM yyyy", Locale.US).format(Date(g.playedAtUtc))}${g.openingName?.let { " · $it" } ?: ""}", Modifier.padding(end = 8.dp))
                }
                Text(
                    when (g.analysisStatus) { "DONE" -> "Report ›"; "RUNNING" -> "Analysing…"; "CANCELLED" -> "Paused"; "FAILED" -> "Failed"; else -> "Open ›" },
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        item { Muted("", Modifier.padding(bottom = 24.dp)) }
    }
}
