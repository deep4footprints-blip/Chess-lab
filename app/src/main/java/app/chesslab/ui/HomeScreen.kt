package app.chesslab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.chesslab.lichess.Game
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class HomeState(val user: String = "", val mine: List<Game> = emptyList(), val opened: List<Game> = emptyList(), val busy: String? = null, val error: String? = null)

@Composable
fun HomeScreen(s: HomeState, onSubmit: (String) -> Unit, onOpen: (Game) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val uri = LocalUriHandler.current
    LazyColumn(Modifier.fillMaxSize().background(Ink.black), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            Column(Modifier.padding(horizontal = 16.dp).padding(top = 28.dp)) {
                T("Chess Lab", size = 38.sp, family = Serif)
                T("What would a human play here, and who wins from it?", Modifier.padding(top = 4.dp, bottom = 20.dp), 14.sp, Ink.soft)
                Row(Modifier.fillMaxWidth().height(50.dp).border(1.dp, Ink.line, RoundedCornerShape(6.dp)), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        if (text.isEmpty()) T("Lichess game link or username", color = Ink.mute, size = 15.sp, lines = 1)
                        BasicTextField(text, { text = it }, Modifier.fillMaxWidth(), singleLine = true, textStyle = TextStyle(Ink.text, 15.sp, fontFamily = Inter), cursorBrush = SolidColor(Ink.gold),
                            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, false, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { if (text.isNotBlank()) onSubmit(text) }))
                    }
                    Box(Modifier.width(76.dp).height(50.dp).clickable(text.isNotBlank() && s.busy == null, "Open", Role.Button) { onSubmit(text) }, Alignment.Center) { T("Open", color = if (text.isNotBlank()) Ink.gold else Ink.mute, weight = 600, size = 15.sp) }
                }
                T(s.busy ?: s.error ?: "You can also share a game from the Lichess app to Chess Lab.", Modifier.padding(top = 10.dp), 13.sp, if (s.busy == null && s.error != null) Ink.bad else Ink.soft)
            }
        }
        if (s.mine.isNotEmpty()) { item { Head("${s.user}’s recent games") }; items(s.mine, { "m" + it.id }) { GameRow(it, s.user) { onOpen(it) } } }
        if (s.opened.isNotEmpty()) { item { Head("Opened before") }; items(s.opened, { "o" + it.id }) { GameRow(it, s.user) { onOpen(it) } } }
        item {
            Column(Modifier.padding(16.dp).padding(top = 20.dp)) {
                T("How it works", size = 15.sp, weight = 500)
                T("Chess Lab runs two neural networks on your phone. They learned from human games, so they answer what people play and how those games end. They do not search for the best move. “These players” is Maia-3, which is told both Lichess ratings. “Two grandmasters” is DSC, tuned on classical games between players above 2400.", Modifier.padding(top = 6.dp), 13.sp, Ink.soft)
                T("Source, credits and licences", Modifier.clickable { uri.openUri("https://github.com/deep4footprints-blip/Chess-lab") }.padding(vertical = 14.dp), 13.sp, Ink.gold)
            }
        }
    }
}

@Composable
private fun Head(t: String) = T(t, Modifier.padding(start = 16.dp, end = 16.dp, top = 30.dp, bottom = 8.dp), 15.sp, weight = 500)

@Composable
private fun GameRow(g: Game, user: String, onClick: () -> Unit) {
    Rule(Modifier.padding(horizontal = 16.dp))
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            T("${g.white.name} ${g.white.rating ?: ""} v ${g.black.name} ${g.black.rating ?: ""}", size = 14.sp, lines = 1)
            T(listOfNotNull(g.opening, g.speed, SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(g.playedAt))).joinToString(" · "), Modifier.padding(top = 2.dp), 12.sp, Ink.mute, lines = 1)
        }
        T(g.result, Modifier.padding(start = 12.dp), 14.sp, Ink.soft, 500)
    }
}
