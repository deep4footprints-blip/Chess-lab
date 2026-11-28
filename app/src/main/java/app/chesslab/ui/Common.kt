package app.chesslab.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.chesslab.domain.Aggregate
import java.util.Locale

fun f1(x: Double?): String = if (x == null) "–" else String.format(Locale.US, "%.1f", x)
fun f2(x: Double?): String = if (x == null) "–" else String.format(Locale.US, "%.2f", x)
fun f3(x: Double?): String = if (x == null) "–" else String.format(Locale.US, "%.3f", x)
fun pct(x: Double?, digits: Int = 1): String = if (x == null) "–" else String.format(Locale.US, "%.${digits}f%%", x * 100)

@Composable
fun Section(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(
        modifier.fillMaxWidth().padding(vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
fun KeyValue(key: String, value: String, valueColor: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(key, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = valueColor)
    }
}

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

@Composable
fun <T> ChipRow(label: String, options: List<Pair<String, T>>, selected: T, onSelect: (T) -> Unit) {
    Column {
        Muted(label)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (text, value) ->
                FilterChip(selected = selected == value, onClick = { onSelect(value) }, label = { Text(text) })
            }
        }
    }
}

/** Sample sizes are shown with every aggregate (spec §10.3). */
fun sampleNote(a: Aggregate): String {
    val range = if (a.firstPlayedUtc != null && a.lastPlayedUtc != null) {
        val f = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        " · ${f.format(java.util.Date(a.firstPlayedUtc!!))} → ${f.format(java.util.Date(a.lastPlayedUtc!!))}"
    } else ""
    return "${a.games} games · ${a.moves} moves$range"
}

@Composable
fun AggregateRows(a: Aggregate) {
    KeyValue("Score", "${pct(a.scorePct)}  (W${a.wins} D${a.draws} L${a.losses})")
    KeyValue("Win rate (decisive games)", pct(a.winRateDecisive))
    KeyValue("Draw rate", pct(a.drawRate))
    KeyValue("Accuracy – game-weighted", f1(a.meanGameAccuracy))
    KeyValue("Accuracy – move-weighted", f1(a.meanMoveAccuracy))
    KeyValue("Median move accuracy", f1(a.medianMoveAccuracy))
    KeyValue("Avg expected-score loss", f3(a.avgLossEs))
    KeyValue("Avg CPL (${a.cplMoves} comparable moves)", f1(a.avgCpl))
    KeyValue("Inaccuracy / mistake / blunder rate", "${pct(a.inaccuracyRate)} / ${pct(a.mistakeRate)} / ${pct(a.blunderRate)}")
    KeyValue("Moves within 0.01 ES loss", pct(a.within001Rate))
    KeyValue("Mean sharpness proxy", f1(a.meanSharpness))
    KeyValue("Sharpness created / reduced (${a.sharpnessMoves} moves)", "${pct(a.sharpnessCreationRate)} / ${pct(a.sharpnessReductionRate)}")
    KeyValue("Net sharpness change per move", f2(a.netSharpnessChange))
    KeyValue("Conversion (clearly winning → win)", a.conversion.value?.let { pct(it) + " (${a.conversion.num}/${a.conversion.den})" } ?: "–")
    KeyValue("Save (clearly worse → draw/win)", a.save.value?.let { pct(it) + " (${a.save.num}/${a.save.den})" } ?: "–")
    KeyValue("Time-trouble error rate (${a.timeTroubleMoves} moves)", pct(a.timeTroubleErrorRate))
    KeyValue("Expected score from native WDL", pct(a.wdlShare, 0))
}
