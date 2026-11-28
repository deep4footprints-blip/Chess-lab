package com.chesslab

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chesslab.data.LichessClient
import com.chesslab.data.LichessGame
import com.chesslab.engine.LocalEngine
import kotlinx.coroutines.launch

private val Ink = Color(0xFF111318)
private val Panel = Color(0xFF1C2028)
private val Muted = Color(0xFF9AA4B2)
private val Accent = Color(0xFF8BC5A5)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ChessLabApp() }
    }
}

@Composable
private fun ChessLabApp() {
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var games by remember { mutableStateOf<List<LichessGame>>(emptyList()) }
    var selected by remember { mutableStateOf<LichessGame?>(null) }
    var moves by remember { mutableStateOf<List<String>>(emptyList()) }
    var ply by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("Connect your Lichess account to get started.") }
    var busy by remember { mutableStateOf(false) }
    var enginePath by remember { mutableStateOf("") }
    var engineStatus by remember { mutableStateOf("LCZero engine not installed") }
    var analysis by remember { mutableStateOf("") }
    var tab by remember { mutableIntStateOf(0) }

    MaterialTheme(colorScheme = darkColorScheme(
        background = Ink, surface = Panel, primary = Accent,
        onBackground = Color.White, onSurface = Color.White
    )) {
        Scaffold(containerColor = Ink) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("♟", fontSize = 30.sp, color = Accent)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("CHESS LAB", style = MaterialTheme.typography.titleLarge)
                        Text("Lichess + local LCZero analysis", color = Muted, style = MaterialTheme.typography.labelSmall)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Games", "Analysis", "Engine").forEachIndexed { i, label ->
                        FilterChip(selected = tab == i, onClick = { tab = i }, label = { Text(label) })
                    }
                }
                Spacer(Modifier.height(12.dp))
                when (tab) {
                    0 -> {
                        Text("LICHESS ACCOUNT", color = Accent, style = MaterialTheme.typography.labelLarge)
                        OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth(), label = { Text("Lichess username") }, singleLine = true)
                        OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), label = { Text("Read-only API token") }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), singleLine = true)
                        Button(
                            onClick = {
                                if (username.isBlank() || token.isBlank()) { status = "Enter username and token."; return@Button }
                                busy = true
                                scope.launch {
                                    try {
                                        val api = LichessClient()
                                        val account = api.verify(token)
                                        val imported = api.games(username.trim(), token, 50)
                                        games = imported
                                        selected = imported.firstOrNull()
                                        moves = selected?.moves?.trim()?.split(Regex("\\s+"))?.filter { it.isNotBlank() } ?: emptyList()
                                        ply = 0
                                        status = "Connected as ${account}. Imported ${imported.size} games."
                                    } catch (e: Exception) {
                                        status = e.message ?: "Unable to connect to Lichess."
                                    } finally { busy = false }
                                }
                            },
                            enabled = !busy, modifier = Modifier.fillMaxWidth()
                        ) { Text(if (busy) "Connecting…" else "Verify & import recent games") }
                        Text(status, color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp))
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(games) { game ->
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = Panel),
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        selected = game
                                        moves = game.moves.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                                        ply = 0
                                        tab = 1
                                    }
                                ) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(game.title, style = MaterialTheme.typography.titleSmall)
                                        Text("${game.speed} • ${game.opening.ifBlank { "Opening unavailable" }}", color = Muted, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                    1 -> {
                        Text(selected?.title ?: "Select a game from Games", color = Muted)
                        Spacer(Modifier.height(8.dp))
                        ChessBoard(moves, ply)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(onClick = { ply = (ply - 1).coerceAtLeast(0) }, enabled = ply > 0) { Text("Previous") }
                            Text("Ply $ply / ${moves.size}", color = Muted)
                            Button(onClick = { ply = (ply + 1).coerceAtMost(moves.size) }, enabled = ply < moves.size) { Text("Next") }
                        }
                        Button(onClick = {
                            scope.launch {
                                try {
                                    val fen = LocalEngine.positionFen(moves.take(ply))
                                    analysis = "Position FEN:\\n$fen\\n\\nConfigure LCZero on the Engine tab to run local analysis."
                                } catch (e: Exception) { analysis = e.message ?: "Could not build position." }
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Text("Prepare current position") }
                        if (analysis.isNotBlank()) Text(analysis, color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    else -> {
                        Text("ON-DEVICE ENGINE", color = Accent, style = MaterialTheme.typography.labelLarge)
                        Text("LCZero runs locally. The engine binary and network weights must be installed/imported into app storage; they are not bundled in this starter APK.", color = Muted)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(enginePath, { enginePath = it }, Modifier.fillMaxWidth(), label = { Text("LCZero executable path") }, singleLine = true)
                        Text(engineStatus, color = Muted)
                        Button(onClick = {
                            engineStatus = if (enginePath.isBlank()) "Import/build an Android ARM64 LCZero binary first." else "Engine path saved for this session. Binary validation is the next integration step."
                        }, modifier = Modifier.fillMaxWidth()) { Text("Configure local engine") }
                        Spacer(Modifier.height(12.dp))
                        Text("Device target: Android ARM64 (arm64-v8a). Use a compatible LCZero build and neural network file. Analysis stays on-device; no cloud engine is used.", color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChessBoard(moves: List<String>, ply: Int) {
    val squares = remember(moves, ply) { LocalEngine.boardGlyphs(moves.take(ply)) }
    Column(Modifier.fillMaxWidth().aspectRatio(1f).padding(2.dp)) {
        for (r in 0..7) Row(Modifier.weight(1f)) {
            for (f in 0..7) {
                val light = (r + f) % 2 == 0
                Box(
                    Modifier.weight(1f).fillMaxHeight().background(if (light) Color(0xFFF0D9B5) else Color(0xFFB58863)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(squares[r * 8 + f], fontSize = 30.sp, color = if (squares[r * 8 + f].firstOrNull()?.isUpperCase() == true) Color(0xFFFAFAF5) else Color(0xFF171717))
                }
            }
        }
    }
}
