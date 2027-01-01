package app.chesslab.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.chesslab.R
import app.chesslab.chess.Move
import app.chesslab.chess.Position
import app.chesslab.chess.sqName
import kotlin.math.abs
import kotlin.math.sqrt

private val PIECES = intArrayOf(R.drawable.wp, R.drawable.wn, R.drawable.wb, R.drawable.wr, R.drawable.wq, R.drawable.wk, R.drawable.bp, R.drawable.bn, R.drawable.bb, R.drawable.br, R.drawable.bq, R.drawable.bk)
private fun slot(p: Int) = abs(p) - 1 + if (p > 0) 0 else 6

/** A likely move: the more likely, the thicker and brighter the arrow. */
data class Arrow(val move: Move, val p: Float)

/** A square pointed out to the reader. Filled ones were right, outlined ones were missed or are just being shown. */
data class Mark(val sq: Int, val color: Color, val filled: Boolean)

@Composable
fun BoardView(pos: Position, last: Move?, flipped: Boolean, arrows: List<Arrow>, animate: Boolean, onMove: (Move) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, hint: Int = -1, marks: List<Mark> = emptyList(), onSquare: ((Int) -> Unit)? = null) {
    val touch by rememberUpdatedState(onSquare)
    val live by rememberUpdatedState(enabled)
    val img: List<ImageBitmap> = PIECES.map { ImageBitmap.imageResource(it) }
    val tm = rememberTextMeasurer()
    var picked by remember(pos) { mutableIntStateOf(-1) }
    var drag by remember(pos) { mutableStateOf<Offset?>(null) }
    var promo by remember(pos) { mutableStateOf<List<Move>?>(null) }
    val slide = remember { Animatable(1f) }
    LaunchedEffect(pos) { if (animate && last != null) { slide.snapTo(0f); slide.animateTo(1f, tween(160)) } else slide.snapTo(1f) }
    val now by rememberUpdatedState(pos)

    fun tryMove(from: Int, to: Int): Boolean {
        val ms = now.legalMoves.filter { it.from == from && it.to == to }
        if (ms.isEmpty()) return false
        if (ms.size > 1) promo = ms else onMove(ms[0])
        return true
    }
    fun mine(s: Int) = live && s >= 0 && now[s] != 0 && (now[s] > 0) == now.white

    Canvas(
        modifier.fillMaxWidth().aspectRatio(1f).semantics { contentDescription = "Chess board, ${if (pos.white) "White" else "Black"} to move" }
            .pointerInput(flipped) {
                detectTapGestures { o ->
                    val s = squareAt(o, size.width / 8f, flipped)
                    touch?.let { if (s >= 0) it(s); return@detectTapGestures }
                    if (picked >= 0 && tryMove(picked, s)) picked = -1 else picked = if (mine(s) && s != picked) s else -1
                }
            }
            .pointerInput(flipped) {
                detectDragGestures(
                    onDragStart = { o -> val s = squareAt(o, size.width / 8f, flipped); picked = if (mine(s)) s else -1; drag = if (picked >= 0) o else null },
                    onDrag = { c, _ -> if (picked >= 0) { c.consume(); drag = c.position } },
                    onDragEnd = { drag?.let { tryMove(picked, squareAt(it, size.width / 8f, flipped)) }; drag = null; picked = -1 },
                    onDragCancel = { drag = null; picked = -1 },
                )
            },
    ) {
        val sq = size.width / 8f
        fun tl(s: Int): Offset { val f = s and 7; val r = s shr 3; return if (flipped) Offset((7 - f) * sq, r * sq) else Offset(f * sq, (7 - r) * sq) }
        fun mid(s: Int) = tl(s) + Offset(sq / 2, sq / 2)
        fun piece(p: Int, at: Offset, k: Float = 1f) {
            val d = (sq * k).toInt(); val o = at - Offset((d - sq) / 2, (d - sq) / 2)
            drawImage(img[slot(p)], dstOffset = IntOffset(o.x.toInt(), o.y.toInt()), dstSize = IntSize(d, d), filterQuality = FilterQuality.High)
        }
        for (s in 0..63) drawRect(if (((s and 7) + (s shr 3)) % 2 == 1) Ink.boardLight else Ink.boardDark, tl(s), Size(sq + 1, sq + 1))
        if (last != null) for (s in listOf(last.from, last.to)) drawRect(Ink.gold.copy(alpha = .38f), tl(s), Size(sq, sq))
        for (k in marks) if (k.filled) drawRect(k.color.copy(alpha = .6f), tl(k.sq), Size(sq, sq))
        if (hint >= 0) drawRect(Ink.gold.copy(alpha = .75f), tl(hint) + Offset(sq * .04f, sq * .04f), Size(sq * .92f, sq * .92f), style = Stroke(sq * .08f))
        if (picked >= 0) drawRect(Ink.gold.copy(alpha = .6f), tl(picked), Size(sq, sq))
        if (pos.inCheck) (0..63).firstOrNull { pos[it] == if (pos.white) 6 else -6 }?.let { drawRect(Ink.bad.copy(alpha = .55f), tl(it), Size(sq, sq)) }
        val style = TextStyle(fontSize = 9.sp, fontFamily = Inter)
        for (i in 0..7) {
            val f = if (flipped) 7 - i else i; val r = if (flipped) i else 7 - i
            val onBottom = (f + (if (flipped) 7 else 0)) % 2 == 1; val onLeft = ((if (flipped) 7 else 0) + r) % 2 == 1
            drawText(tm.measure("${'a' + f}", style.copy(color = if (onBottom) Ink.boardDark else Ink.boardLight)), topLeft = Offset(i * sq + sq - 8.dp.toPx(), size.height - 13.dp.toPx()))
            drawText(tm.measure("${r + 1}", style.copy(color = if (onLeft) Ink.boardDark else Ink.boardLight)), topLeft = Offset(2.dp.toPx(), i * sq + 1.dp.toPx()))
        }
        for (s in 0..63) {
            val p = pos[s]; if (p == 0 || (drag != null && s == picked)) continue
            if (last != null && s == last.to && slide.value < 1f) piece(p, tl(last.from) + (tl(s) - tl(last.from)) * slide.value) else piece(p, tl(s))
        }
        for (k in marks) if (!k.filled) drawRect(k.color, tl(k.sq) + Offset(sq * .045f, sq * .045f), Size(sq * .91f, sq * .91f), style = Stroke(sq * .09f))
        if (picked < 0) for (a in arrows.asReversed()) arrow(mid(a.move.from), mid(a.move.to), a.p, sq)
        if (picked >= 0) for (t in pos.legalMoves.filter { it.from == picked }.map { it.to }.toSet())
            if (pos[t] == 0) drawCircle(Color.Black.copy(alpha = .32f), sq * .15f, mid(t)) else drawCircle(Color.Black.copy(alpha = .32f), sq * .44f, mid(t), style = Stroke(sq * .08f))
        drag?.let { if (picked >= 0) piece(pos[picked], it - Offset(sq / 2, sq * .9f), 1.35f) }
    }

    promo?.let { ms ->
        Dialog(onDismissRequest = { promo = null }) {
            Row(Modifier.background(Ink.boardLight)) {
                ms.forEach { m -> Image(img[slot(if (pos.white) m.promo else -m.promo)], "Promote on ${sqName(m.to)}", Modifier.size(64.dp).clickable { promo = null; onMove(m) }.padding(4.dp)) }
            }
        }
    }
}

private fun squareAt(o: Offset, sq: Float, flipped: Boolean): Int {
    val x = (o.x / sq).toInt(); val y = (o.y / sq).toInt()
    if (x !in 0..7 || y !in 0..7) return -1
    return if (flipped) y * 8 + 7 - x else (7 - y) * 8 + x
}

private fun DrawScope.arrow(a: Offset, b: Offset, p: Float, sq: Float) {
    val v = b - a; val len = sqrt(v.x * v.x + v.y * v.y); if (len < 1f) return
    val u = v / len; val w = sq * (.07f + .13f * p); val head = sq * (.24f + .16f * p)
    val c = Color(0xFFC2841A).copy(alpha = (.55f + .45f * p).coerceAtMost(.95f)); val neck = b - u * head
    drawLine(c, a + u * (sq * .22f), neck, w, StrokeCap.Butt)
    val n = Offset(-u.y, u.x) * (head * .62f)
    drawPath(Path().apply { moveTo(b.x, b.y); lineTo(neck.x + n.x, neck.y + n.y); lineTo(neck.x - n.x, neck.y - n.y); close() }, c)
}
