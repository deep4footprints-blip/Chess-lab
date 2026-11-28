package app.chesslab.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/** One plotted series. Null values are MISSING data and are drawn as gaps, never as zero. */
data class Series(
    val label: String,
    val color: Color,
    val values: List<Double?>,
    /** Parallel list: true = mate score at this point, drawn with a distinct marker. */
    val mateMarkers: List<Boolean>? = null,
)

private fun fmt(v: Double): String = String.format(Locale.US, if (kotlin.math.abs(v) >= 100) "%.0f" else "%.2f", v)

/**
 * Line chart with tap/drag selection. [unit]/[perspective] are shown in the caption so every chart
 * states what it measures; [sampleNote] shows sample sizes (spec §12).
 */
@Composable
fun LineChart(
    title: String,
    caption: String,
    series: List<Series>,
    selected: Int?,
    onSelect: ((Int) -> Unit)?,
    modifier: Modifier = Modifier,
    yMin: Double? = null,
    yMax: Double? = null,
    zeroLine: Boolean = false,
    xLabels: List<String>? = null,
) {
    val measurer = rememberTextMeasurer()
    val all = series.flatMap { it.values }.filterNotNull()
    val n = series.maxOfOrNull { it.values.size } ?: 0
    Column(modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (all.isEmpty() || n < 2) {
            Text("No data yet", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 18.dp))
        } else {
            var lo = yMin ?: all.min()
            var hi = yMax ?: all.max()
            if (hi - lo < 1e-9) { lo -= 1; hi += 1 }
            if (yMin == null || yMax == null) { val pad = (hi - lo) * 0.08; if (yMin == null) lo -= pad; if (yMax == null) hi += pad }
            val grid = MaterialTheme.colorScheme.outline
            val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
            val selColor = MaterialTheme.colorScheme.onSurface
            Canvas(
                Modifier.fillMaxWidth().height(150.dp)
                    .pointerInput(n, onSelect) {
                        if (onSelect != null) {
                            detectTapGestures { o -> onSelect((o.x / size.width * (n - 1)).let { Math.round(it).toInt() }.coerceIn(0, n - 1)) }
                        }
                    }
                    .pointerInput(n, onSelect) {
                        if (onSelect != null) {
                            detectDragGestures { change, _ ->
                                change.consume()
                                onSelect((change.position.x / size.width * (n - 1)).let { Math.round(it).toInt() }.coerceIn(0, n - 1))
                            }
                        }
                    },
            ) {
                val left = 34.dp.toPx()
                val w = size.width - left
                val h = size.height
                fun x(i: Int) = left + (if (n == 1) 0f else i * w / (n - 1))
                fun y(v: Double) = (h - ((v - lo) / (hi - lo) * h)).toFloat()
                val style = TextStyle(fontSize = 10.sp, color = labelColor)
                for (v in listOf(lo, (lo + hi) / 2, hi)) {
                    drawLine(grid, Offset(left, y(v)), Offset(size.width, y(v)), strokeWidth = 1f)
                    val t = measurer.measure(fmt(v), style)
                    drawText(t, topLeft = Offset(0f, (y(v) - t.size.height / 2f).coerceIn(0f, h - t.size.height)))
                }
                if (zeroLine && lo < 0 && hi > 0) drawLine(labelColor, Offset(left, y(0.0)), Offset(size.width, y(0.0)), strokeWidth = 2f)
                for (s in series) {
                    val path = Path()
                    var open = false
                    for ((i, v) in s.values.withIndex()) {
                        if (v == null) { open = false; continue }
                        val px = x(i); val py = y(v.coerceIn(lo, hi))
                        if (!open) { path.moveTo(px, py); open = true } else path.lineTo(px, py)
                    }
                    drawPath(path, s.color, style = Stroke(width = 3f))
                    s.mateMarkers?.forEachIndexed { i, isMate ->
                        val v = s.values.getOrNull(i)
                        if (isMate && v != null) drawCircle(Color(0xFFFF4D8D), radius = 6f, center = Offset(x(i), y(v.coerceIn(lo, hi))), style = Stroke(width = 3f))
                    }
                    // isolated points (neighbours missing) would otherwise be invisible
                    for ((i, v) in s.values.withIndex()) {
                        if (v == null) continue
                        val prevMissing = s.values.getOrNull(i - 1) == null
                        val nextMissing = s.values.getOrNull(i + 1) == null
                        if (prevMissing && nextMissing) drawCircle(s.color, 3f, Offset(x(i), y(v.coerceIn(lo, hi))))
                    }
                }
                if (selected != null && selected in 0 until n) {
                    drawLine(selColor, Offset(x(selected), 0f), Offset(x(selected), h), strokeWidth = 2f)
                }
            }
            if (xLabels != null && xLabels.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(start = 34.dp)) {
                    Text(xLabels.first(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    Text(xLabels.last(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (series.size > 1) {
                Row {
                    series.forEach {
                        Text("● ${it.label}  ", color = it.color, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        Text(caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Signed bar chart (used for ΔSharpness). Missing values are skipped, not drawn as zero bars. */
@Composable
fun BarChart(
    title: String,
    caption: String,
    values: List<Double?>,
    selected: Int?,
    onSelect: ((Int) -> Unit)?,
    modifier: Modifier = Modifier,
    positive: Color = Color(0xFFE07A5F),
    negative: Color = Color(0xFF6FA3EF),
) {
    val n = values.size
    val present = values.filterNotNull()
    Column(modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (present.isEmpty()) {
            Text("No data yet", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 18.dp))
        } else {
            val maxAbs = (present.maxOf { kotlin.math.abs(it) }).coerceAtLeast(1.0)
            val axis = MaterialTheme.colorScheme.outline
            val selColor = MaterialTheme.colorScheme.onSurface
            Canvas(
                Modifier.fillMaxWidth().height(110.dp).pointerInput(n, onSelect) {
                    if (onSelect != null) detectTapGestures { o -> onSelect((o.x / size.width * n).toInt().coerceIn(0, n - 1)) }
                },
            ) {
                val mid = size.height / 2f
                drawLine(axis, Offset(0f, mid), Offset(size.width, mid), strokeWidth = 1.5f)
                val bw = size.width / n
                for ((i, v) in values.withIndex()) {
                    if (v == null) continue
                    val hgt = (kotlin.math.abs(v) / maxAbs * (mid - 4f)).toFloat()
                    val top = if (v >= 0) mid - hgt else mid
                    drawRect(if (v >= 0) positive else negative, Offset(i * bw + bw * 0.1f, top), Size(bw * 0.8f, hgt.coerceAtLeast(1f)))
                }
                if (selected != null && selected in 0 until n) drawRect(selColor.copy(alpha = 0.18f), Offset(selected * bw, 0f), Size(bw, size.height))
            }
        }
        Text(caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
