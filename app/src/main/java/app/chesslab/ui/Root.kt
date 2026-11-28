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
    val lastTab by vm.lastTab.collectAsStateWithLifecycle()
    val detail = route is Route.Game || route is Route.Report

    BackHandler(enabled = detail) {
        when (val r = route) {
            is Route.Game -> vm.navigate(Route.Report(r.id))
            else -> vm.navigate(lastTab)
        }
    }

    Scaffold(
        bottomBar = {
            if (!detail) {
                NavigationBar {
                    listOf(
                        Triple(Route.Analyze, "🔍", "Analyse"),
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
                Route.Analyze -> AnalyzeScreen(vm)
                // Bulk import and Insights need a Lichess account; single games do not.
                Route.Games -> if (connected) GamesScreen(vm) else ConnectScreen(vm)
                Route.Insights -> if (connected) InsightsScreen(vm) else ConnectScreen(vm)
                Route.Engine -> EngineScreen(vm)
                Route.Settings -> SettingsScreen(vm)
                is Route.Report -> ReportScreen(r.id, r.startPly, onBack = { vm.navigate(lastTab) }, onRaw = { vm.navigate(Route.Game(r.id)) })
                is Route.Game -> GameScreen(r.id) { vm.navigate(Route.Report(r.id)) }
            }
        }
    }
}
