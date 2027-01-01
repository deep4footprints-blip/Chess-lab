package app.chesslab

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.chesslab.lichess.Game
import app.chesslab.lichess.Lichess
import app.chesslab.ui.GameScreen
import app.chesslab.ui.HomeScreen
import app.chesslab.ui.HomeState
import app.chesslab.ui.Ink
import app.chesslab.ui.LabTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A game on screen, seen from the bottom by [blackBelow]. */
data class Open(val game: Game, val blackBelow: Boolean)

class HomeModel(private val app: android.app.Application) : AndroidViewModel(app) {
    private val store = (app as ChessLab).store
    val home = MutableStateFlow(HomeState(user = store.user))
    val open = MutableStateFlow<Open?>(null)

    init {
        viewModelScope.launch { val o = withContext(Dispatchers.IO) { store.opened() }; home.update { it.copy(opened = o) } }
        if (store.user.isNotEmpty()) load("Fetching ${store.user}’s games…") { recent(store.user) }
    }

    private fun load(what: String, job: suspend () -> Unit) = viewModelScope.launch {
        home.update { it.copy(busy = what, error = null) }
        try { job(); home.update { it.copy(busy = null) } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { home.update { it.copy(busy = null, error = if (e is app.chesslab.lichess.LichessError) e.message else "Could not reach Lichess. Check your connection.") } }
    }

    private suspend fun recent(user: String) {
        val g = withContext(Dispatchers.IO) { Lichess.recent(user) }
        if (g.isEmpty()) throw app.chesslab.lichess.LichessError("$user has no standard games to show.")
        store.user = user; home.update { it.copy(user = user, mine = g) }
    }

    /** A game link, shared text containing one, or a Lichess username. */
    fun submit(text: String) {
        val link = Lichess.findGame(text)
        when {
            link != null -> load("Opening the game…") { show(withContext(Dispatchers.IO) { Lichess.game(link.first) }, link.second) }
            Regex("""(?:https?://)?(?:www\.)?(?:lichess\.org/@/)?([\w-]{2,30})/?""").matchEntire(text.trim()) != null -> {
                val u = text.trim().trimEnd('/').substringAfterLast('/')
                load("Fetching $u’s games…") { recent(u) }
            }
            else -> home.update { it.copy(error = "That is not a Lichess game link or username.") }
        }
    }

    fun show(g: Game, side: String? = null) {
        open.value = Open(g, if (side != null) side == "black" else g.black.name.equals(store.user, true))
        viewModelScope.launch { val o = withContext(Dispatchers.IO) { store.keep(g); store.opened() }; home.update { it.copy(opened = o) } }
    }
}

class MainActivity : ComponentActivity() {
    private val model: HomeModel by viewModels()

    override fun onCreate(state: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0)); super.onCreate(state)
        if (state == null) take(intent)
        setContent {
            LabTheme {
                Box(Modifier.fillMaxSize().background(Ink.black).safeDrawingPadding()) {
                    val open by model.open.collectAsStateWithLifecycle(); val home by model.home.collectAsStateWithLifecycle()
                    val o = open
                    if (o == null) HomeScreen(home, model::submit) { model.show(it) }
                    else {
                        val m: GameModel = viewModel(key = o.game.id, factory = viewModelFactory { initializer { GameModel(application, o.game) } })
                        GameScreen(m, o.blackBelow) { m.stop(); model.open.value = null }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); take(intent) }

    private fun take(i: Intent?) {
        val t = if (i?.action == Intent.ACTION_SEND) i.getStringExtra(Intent.EXTRA_TEXT) else i?.dataString
        if (t != null) model.submit(t)
    }
}
