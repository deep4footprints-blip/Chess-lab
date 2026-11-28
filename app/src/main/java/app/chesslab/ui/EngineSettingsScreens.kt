package app.chesslab.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chesslab.domain.MetricConfig
import app.chesslab.engine.EngineStatus

@Composable
fun EngineScreen(vm: MainViewModel) {
    val status by vm.engineStatus.collectAsStateWithLifecycle()
    val s by vm.engineSettings.collectAsStateWithLifecycle()
    val test by vm.selfTest.collectAsStateWithLifecycle()
    val busy by vm.selfTestBusy.collectAsStateWithLifecycle()
    val cores = remember { Runtime.getRuntime().availableProcessors() }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item { Text("Engine", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp)) }
        item {
            Section("Status") {
                when (val e = status) {
                    is EngineStatus.Ready -> {
                        KeyValue("Engine", e.info.name)
                        KeyValue("Version", e.info.version)
                        KeyValue("Device ABI", e.info.deviceAbi)
                        KeyValue("Binary architecture", e.info.elfMachine)
                        KeyValue("Binary size", "${e.info.sizeBytes / 1024 / 1024} MiB")
                        KeyValue("SHA-256", e.info.sha256.take(16) + "…")
                        KeyValue("Native WDL", if (e.info.supportsWdl) "supported" else "not supported")
                        Muted("Stockfish runs locally on this device as a native library. No position is sent anywhere.")
                    }
                    is EngineStatus.Failed -> {
                        Text("Engine unavailable [${e.code}]", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleSmall)
                        Text(e.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    EngineStatus.Checking -> Muted("Checking…")
                    EngineStatus.Unchecked -> Muted("Not checked yet.")
                }
                OutlinedButton(onClick = { vm.runSelfTest() }, enabled = !busy) { Text("Run self-test") }
                test?.forEach { Muted(it) }
            }
        }
        item {
            Section("Search budget and resources") {
                Muted("Budget key: ${s.budgetKey()}. Positions are only compared (ΔSharpness) when analysed with the same budget.")
                ChipRow<app.chesslab.data.SpeedPreset?>("Analysis speed", app.chesslab.data.SpeedPreset.values().map { it.label to it }, s.preset()) { p -> if (p != null) vm.updateEngineSettings(s.withPreset(p)) }
                Muted(s.preset()?.let { "${it.note} · ${it.movetimeMs} ms per position, depth cap ${it.depth}, ${it.multiPv} lines" } ?: "Custom: ${s.movetimeMs} ms per position, depth cap ${s.depth}")
                Text("Time per position: ${s.movetimeMs} ms", style = MaterialTheme.typography.titleSmall)
                Slider(value = s.movetimeMs.toFloat(), onValueChange = { vm.updateEngineSettings(s.copy(movetimeMs = (it / 50).toLong() * 50)) }, valueRange = 100f..3000f)
                Text("Depth cap ${s.depth}", style = MaterialTheme.typography.titleSmall)
                Slider(value = s.depth.toFloat(), onValueChange = { vm.updateEngineSettings(s.copy(depth = it.toInt())) }, valueRange = 8f..30f, steps = 21)
                ChipRow("MultiPV (candidate lines; 2+ needed for sharpness)", (1..5).map { "$it" to it }, s.multiPv) { vm.updateEngineSettings(s.copy(multiPv = it)) }
                ChipRow("Threads (device has $cores cores)", (1..minOf(cores, 8)).map { "$it" to it }, s.threads) { vm.updateEngineSettings(s.copy(threads = it)) }
                ChipRow("Hash (MB)", listOf(16, 32, 64, 128, 256, 512).map { "$it" to it }, s.hashMb) { vm.updateEngineSettings(s.copy(hashMb = it)) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Re-check mistakes and blunders deeper")
                        Muted("Repeats flagged positions with 3× the time and depth +${s.recheckExtraDepth}. More reliable labels, slower.")
                    }
                    Switch(checked = s.recheck, onCheckedChange = { vm.updateEngineSettings(s.copy(recheck = it)) })
                }
                Muted("Multiple threads make results slightly non-deterministic. Use 1 thread when you need exactly repeatable analysis.")
                OutlinedButton(onClick = { vm.resetEngineSettings() }) { Text("Reset to recommended for this device") }
            }
        }
        item { Muted("", Modifier.padding(bottom = 24.dp)) }
    }
}

@Composable
fun SettingsScreen(vm: MainViewModel) {
    val username by vm.username.collectAsStateWithLifecycle()
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    val cfg = remember { MetricConfig() }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item { Text("Settings", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp)) }
        item {
            Section("Lichess account") {
                KeyValue("Connected as", username ?: "–")
                OutlinedButton(onClick = { confirmDisconnect = true }) { Text("Disconnect and forget token") }
                Muted("Disconnecting removes the token from this device. To revoke it everywhere, delete it under API access tokens on lichess.org.")
            }
        }
        item {
            Section("Metric definitions (version ${cfg.version})") {
                Muted("These are Chess Lab's own proposed definitions. They are not Lichess accuracy and do not reproduce LCZero Live.")
                KeyValue("Expected score", "ES = W + 0.5·D (native WDL)")
                KeyValue("Fallback model", "logistic, k = ${cfg.logisticK} (approximation, labelled)")
                KeyValue("Move accuracy", "100·(1 − Loss_ES)^${cfg.accuracyQ}")
                KeyValue("Excellent", "Loss_ES ≤ ${cfg.excellentMax}")
                KeyValue("Good", "≤ ${cfg.goodMax}")
                KeyValue("Inaccuracy", "≤ ${cfg.inaccuracyMax}")
                KeyValue("Mistake", "≤ ${cfg.mistakeMax}")
                KeyValue("Blunder", "> ${cfg.mistakeMax}")
                KeyValue("Best", "played move = engine top line")
                KeyValue("Sharpness proxy A", "100 × stdev(ES of MultiPV candidates)")
                KeyValue("ΔSharpness", "after − before, same budget only")
                KeyValue("Creation/reduction threshold", "|Δ| > ${cfg.sharpnessDeltaThreshold} points")
                KeyValue("Clearly winning / worse", "ES ≥ ${cfg.clearlyWinningEs} / ≤ ${cfg.clearlyWorseEs}")
                KeyValue("Time trouble", "< min(${cfg.timeTroubleSeconds}s, ${(cfg.timeTroubleFraction * 100).toInt()}% of base time)")
                Muted("Risk is shown as separate components (loss, candidate spread, sharpness). No composite risk score is shipped until it is calibrated.")
                OutlinedButton(onClick = { vm.recomputeAllMetrics() }) { Text("Recompute metrics from stored engine output") }
            }
        }
        item {
            Section("Data and privacy") {
                Muted("Games and analysis are stored only on this device. The Lichess token is kept in Keystore-backed encrypted storage and never logged or exported.")
                OutlinedButton(onClick = { confirmDelete = true }) { Text("Delete all games and analysis") }
            }
        }
        item {
            Section("About") {
                Muted("Chess Lab 0.1.0 · games from Lichess · analysis by Stockfish (GPLv3, https://stockfishchess.org) running locally. This app is distributed under GPLv3 with Stockfish; source: github.com/deep4footprints-blip/chess-lab.")
            }
            Muted("", Modifier.padding(bottom = 24.dp))
        }
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete all data?") },
        text = { Text("This removes every imported game and all analysis from this device. Games on Lichess are not affected.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; vm.deleteAllData() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
    if (confirmDisconnect) AlertDialog(
        onDismissRequest = { confirmDisconnect = false },
        title = { Text("Disconnect?") },
        text = { Text("The token is removed from this device. Stored games stay.") },
        confirmButton = { TextButton(onClick = { confirmDisconnect = false; vm.disconnect() }) { Text("Disconnect") } },
        dismissButton = { TextButton(onClick = { confirmDisconnect = false }) { Text("Cancel") } },
    )
}
