package app.chesslab.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.chesslab.insight.Tone

val WhiteSide = Color(0xFFEDEDED)
val BlackSide = Color(0xFF2A2C33)

fun toneColor(t: Tone): Color = when (t) {
    Tone.GREAT -> Color(0xFF5BD18B)
    Tone.GOOD -> Color(0xFF9BC97A)
    Tone.NEUTRAL -> Color(0xFF8A8F99)
    Tone.DUBIOUS -> Color(0xFFE8C14A)
    Tone.BAD -> Color(0xFFF0902F)
    Tone.TERRIBLE -> Color(0xFFF0564A)
}

/** Vertical evaluation bar: white share from the bottom (or top when the board is flipped). */
@Composable
fun EvalBar(esWhite: Double?, flipped: Boolean, modifier: Modifier = Modifier) {
    val v = (esWhite ?: 0.5).coerceIn(0.0, 1.0).toFloat()
    Canvas(modifier.width(14.dp).fillMaxHeight()) {
        drawRect(BlackSide, Offset.Zero, size)
        val h = size.height * v
        if (flipped) drawRect(WhiteSide, Offset(0f, 0f), Size(size.width, h))
        else drawRect(WhiteSide, Offset(0f, size.height - h), Size(size.width, h))
        drawLine(Color(0xFF7FB0FF), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 2f)
    }
}

/** Big symbol badge (!!, !, ★, ?!, ?, ??). */
@Composable
fun SymbolBadge(symbol: String, tone: Tone, modifier: Modifier = Modifier) {
    Box(
        modifier.size(40.dp).background(toneColor(tone), RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) { Text(symbol, color = Color(0xFF0B0B0D), fontWeight = FontWeight.Bold, fontSize = 18.sp, textAlign = TextAlign.Center) }
}

/** Winning chances before → after, as two stacked horizontal bars for the mover. */
@Composable
fun WinShift(moverIsWhite: Boolean, before: Double?, after: Double?) {
    if (before == null || after == null) return
    val col = if (moverIsWhite) WhiteSide else Color(0xFF9AA3B5)
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        listOf("Before" to before, "After" to after).forEach { (label, v) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(48.dp))
                Box(Modifier.weight(1f).height(10.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(5.dp))) {
                    Box(Modifier.fillMaxWidth(v.toFloat().coerceIn(0.01f, 1f)).height(10.dp).background(col, RoundedCornerShape(5.dp)))
                }
                Text(" ${(v * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(40.dp))
            }
        }
    }
}

/** Circular accuracy gauge. */
@Composable
fun AccuracyRing(value: Double?, label: String, color: Color, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(86.dp)) {
                val stroke = 9.dp.toPx()
                val d = size.minDimension - stroke
                val tl = Offset(stroke / 2, stroke / 2)
                drawArc(track, -90f, 360f, false, tl, Size(d, d), style = Stroke(stroke))
                if (value != null) drawArc(color, -90f, (value / 100.0 * 360).toFloat(), false, tl, Size(d, d), style = Stroke(stroke, cap = StrokeCap.Round))
            }
            Text(value?.let { String.format(java.util.Locale.US, "%.0f", it) } ?: "–", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/** White-vs-Black comparison bar for one feature (larger = better for that side). */
@Composable
fun CompareBar(title: String, white: Int, black: Int, note: String? = null) {
    val total = (white + black).coerceAtLeast(1)
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row {
            Text("$white", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(32.dp))
            Text(title, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            Text("$black", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(32.dp), textAlign = TextAlign.End)
        }
        Row(Modifier.fillMaxWidth().height(8.dp)) {
            val wf = (white.toFloat() / total).coerceIn(0.02f, 0.98f)
            Box(Modifier.weight(wf).fillMaxHeight().background(WhiteSide, RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp)))
            Box(Modifier.weight(1f - wf).fillMaxHeight().background(Color(0xFF5B6273), RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)))
        }
        note?.let { Muted(it) }
    }
}

/**
 * Winning-chances graph (White's expected score), filled like a mountain: white area above the
 * axis is White's share. Coloured dots mark inaccuracies/mistakes/blunders. Tap or drag to jump.
 */
@Composable
fun WinChart(es: List<Double?>, markers: Map<Int, Pair<Color, Boolean>>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, height: androidx.compose.ui.unit.Dp = 120.dp) {
    val n = es.size
    val selColor = MaterialTheme.colorScheme.primary
    Canvas(
        modifier.fillMaxWidth().height(height)
            .background(BlackSide, RoundedCornerShape(8.dp))
            .pointerInput(n) { detectTapGestures { o -> if (n > 1) onSelect(Math.round(o.x / size.width * (n - 1)).coerceIn(0, n - 1)) } }
            .pointerInput(n) {
                detectDragGestures { ch, _ -> ch.consume(); if (n > 1) onSelect(Math.round(ch.position.x / size.width * (n - 1)).coerceIn(0, n - 1)) }
            },
    ) {
        if (n < 2) return@Canvas
        val w = size.width; val h = size.height
        fun x(i: Int) = i * w / (n - 1)
        fun y(v: Double) = (h - v * h).toFloat()
        // carry the last known value across gaps so the area stays continuous
        var last = 0.5
        val vals = es.map { v -> (v ?: last).also { last = it } }
        val path = Path().apply {
            moveTo(0f, h)
            for (i in 0 until n) lineTo(x(i), y(vals[i]))
            lineTo(w, h)
            close()
        }
        drawPath(path, WhiteSide.copy(alpha = 0.92f))
        drawLine(Color(0xFF7FB0FF).copy(alpha = 0.6f), Offset(0f, h / 2), Offset(w, h / 2), strokeWidth = 1.5f)
        for ((i, spec) in markers) {
            if (i !in 0 until n) continue
            val rad = (if (spec.second) 5.0 else 2.5).dp.toPx()
            drawCircle(spec.first, radius = rad, center = Offset(x(i), y(vals[i])))
            if (spec.second) drawCircle(Color.Black, radius = rad, center = Offset(x(i), y(vals[i])), style = Stroke(1.5f))
        }
        if (selected in 0 until n) drawLine(selColor, Offset(x(selected), 0f), Offset(x(selected), h), strokeWidth = 3f)
    }
}
