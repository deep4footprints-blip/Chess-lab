package app.chesslab.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.chesslab.domain.Aggregate
import app.chesslab.domain.GamePhase

@Composable
fun InsightsScreen(vm: MainViewModel) {
    val ins by vm.insights.collectAsStateWithLifecycle()
    val filters by vm.filters.collectAsStateWithLifecycle()
    val total by vm.allGames.collectAsStateWithLifecycle()

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            Column(Modifier.padding(top = 16.dp)) {
                Text("Insights", style = MaterialTheme.typography.headlineSmall)
                Muted("${ins.eligibleGames} analysed games match the current filters (of ${total.size} stored). Filters are set on the Games tab${if (filters != GameFilters()) " – currently active" else ""}.")
            }
        }
        val overall = ins.overall
        if (overall == null) {
            item { Section("Nothing to show yet") { Muted("Analyse some games first. Every number here is computed from stored engine output and shows its sample size.") } }
            return@LazyColumn
        }
        item { Section("Overall") { Muted(sampleNote(overall)); AggregateRows(overall) } }
        item {
            Section("Trends by month") {
                val labels = ins.trend.map { it.label }
                LineChart(
                    "Accuracy trend", "Game-weighted mean accuracy per month. Games per month: ${ins.trend.joinToString(", ") { it.games.toString() }}.",
                    listOf(Series("Accuracy", Color(0xFF7FB0FF), ins.trend.map { it.accuracy })), null, null, xLabels = labels,
                )
                LineChart(
                    "Mistake and blunder rates", "% of moves per month. Moves per month: ${ins.trend.joinToString(", ") { it.moves.toString() }}.",
                    listOf(
                        Series("Mistakes", Color(0xFFF0902F), ins.trend.map { it.mistakeRate?.times(100) }),
                        Series("Blunders", Color(0xFFF0564A), ins.trend.map { it.blunderRate?.times(100) }),
                    ), null, null, xLabels = labels,
                )
                if (ins.trend.size < 3) Muted("Fewer than 3 months of data – trends are not meaningful yet.")
            }
        }
        item { Breakdown("By colour", ins.byColor.map { (if (it.key == "WHITE") "White" else "Black") to it.value }) }
        item { Breakdown("By time control", ins.bySpeed.map { it.key.replaceFirstChar { c -> c.uppercase() } to it.value }) }
        item { Breakdown("By game phase (moves split by phase)", ins.byPhase.map { phaseName(it.key) to it.value }) }
        item { Breakdown("By opening (top 10 by games)", ins.byOpening) }
        item {
            val tips = recommendations(ins)
            Section("Training pointers") {
                if (tips.isEmpty()) Muted("No repeated pattern clears the evidence thresholds yet.")
                tips.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                Muted("Descriptive tendencies from your own games – not proof of intent. Each rule needs a minimum sample.")
            }
        }
        item { Muted("", Modifier.padding(bottom = 24.dp)) }
    }
}

private fun phaseName(p: GamePhase) = p.name.lowercase().replaceFirstChar { it.uppercase() }

@Composable
private fun Breakdown(title: String, rows: List<Pair<String, Aggregate>>) {
    Section(title) {
        if (rows.isEmpty()) Muted("No data")
        rows.forEach { (name, a) ->
            Column(Modifier.padding(vertical = 4.dp)) {
                Row { Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall); Text("acc ${f1(a.meanGameAccuracy)}", style = MaterialTheme.typography.titleSmall) }
                Muted("score ${pct(a.scorePct, 0)} · mistake ${pct(a.mistakeRate)} · blunder ${pct(a.blunderRate)} · ${a.games} games, ${a.moves} moves")
            }
        }
    }
}

/** Evidence-gated, rules-based pointers (spec P2: training recommendations from repeated patterns). */
internal fun recommendations(ins: InsightsUi): List<String> {
    val o = ins.overall ?: return emptyList()
    val out = ArrayList<String>()
    fun err(a: Aggregate) = (a.mistakeRate ?: 0.0) + (a.blunderRate ?: 0.0)

    ins.byPhase.filterValues { it.moves >= 30 }.maxByOrNull { err(it.value) }?.let { (p, a) ->
        if (err(a) > err(o) * 1.25 && err(a) > 0.0) out += "Most costly phase: ${phaseName(p).lowercase()} – ${pct(err(a))} of moves are mistakes/blunders vs ${pct(err(o))} overall (${a.moves} moves)."
    }
    ins.byOpening.filter { it.second.games >= 3 && it.second.meanGameAccuracy != null && o.meanGameAccuracy != null }
        .minByOrNull { it.second.meanGameAccuracy!! }?.let { (name, a) ->
            if (a.meanGameAccuracy!! <= o.meanGameAccuracy!! - 5) out += "Review your $name games: accuracy ${f1(a.meanGameAccuracy)} vs ${f1(o.meanGameAccuracy)} overall (${a.games} games)."
        }
    val w = ins.byColor["WHITE"]; val b = ins.byColor["BLACK"]
    if (w != null && b != null && w.games >= 5 && b.games >= 5 && w.meanGameAccuracy != null && b.meanGameAccuracy != null) {
        val gap = w.meanGameAccuracy!! - b.meanGameAccuracy!!
        if (kotlin.math.abs(gap) >= 3) out += "You play noticeably better as ${if (gap > 0) "White" else "Black"} (accuracy gap ${f1(kotlin.math.abs(gap))} points over ${w.games}/${b.games} games)."
    }
    if (o.timeTroubleMoves >= 15 && o.timeTroubleErrorRate != null && err(o) > 0 && o.timeTroubleErrorRate!! > 2 * err(o)) {
        out += "Time trouble hurts: ${pct(o.timeTroubleErrorRate)} of moves played with little time are mistakes/blunders vs ${pct(err(o))} overall (${o.timeTroubleMoves} moves)."
    }
    o.conversion.value?.let { if (o.conversion.den >= 5 && it < 0.7) out += "Converting winning positions: ${o.conversion.num}/${o.conversion.den} (${pct(it, 0)}) of games where you were clearly winning ended in a win." }
    o.save.value?.let { if (o.save.den >= 5 && it < 0.25) out += "Defending worse positions: you saved ${o.save.num}/${o.save.den} games from clearly worse positions." }
    return out
}
