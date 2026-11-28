package app.chesslab.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun ChessLabRoot(vm: MainViewModel) {
    val connected by vm.connected.collectAsStateWithLifecycle()
    val route by vm.route.collectAsStateWithLifecycle()

    BackHandler(enabled = route is Route.Game) { vm.navigate(Route.Games) }

    if (!connected) {
        ConnectScreen(vm)
        return
    }
    Scaffold(
        bottomBar = {
            if (route !is Route.Game) {
                NavigationBar {
                    listOf(
                        Triple(Route.Games, "♞", "Games"),
                        Triple(Route.Insights, "📈", "Insights"),
                        Triple(Route.Engine, "⚙", "Engine"),
                        Triple(Route.Settings, "☰", "Settings"),
                    ).forEach { (r, icon, label) ->
                        NavigationBarItem(selected = route == r, onClick = { vm.navigate(r) }, icon = { Text(icon) }, label = { Text(label) })
                    }
                }
            }
        },
    ) { inner ->
        Box(Modifier.padding(inner)) {
            when (val r = route) {
                Route.Games -> GamesScreen(vm)
                Route.Insights -> InsightsScreen(vm)
                Route.Engine -> EngineScreen(vm)
                Route.Settings -> SettingsScreen(vm)
                is Route.Game -> GameScreen(r.id) { vm.navigate(Route.Games) }
            }
        }
    }
}
