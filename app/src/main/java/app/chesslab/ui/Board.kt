package app.chesslab.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import app.chesslab.chess.ChessSupport

private val LIGHT = Color(0xFFD8D3C4)
private val DARK = Color(0xFF6F8CA6)

/** Text-presentation selector so Android never renders chess glyphs as colour emoji. */
private const val VS15 = "︎"

private fun glyph(c: Char): String = when (c.lowercaseChar()) {
    'k' -> "♚"
    'q' -> "♛"
    'r' -> "♜"
    'b' -> "♝"
    'n' -> "♞"
    'p' -> "♟"
    else -> ""
} + VS15

/** Square indices use 0 = a8 … 63 = h1. */
data class BoardArrow(val from: Int, val to: Int, val color: Color)
data class BoardMark(val square: Int, val color: Color)

private fun DrawScope.arrow(a: Offset, b: Offset, color: Color, sq: Float) {
    val dx = b.x - a.x; val dy = b.y - a.y
    val len = kotlin.math.sqrt(dx * dx + dy * dy)
    if (len < 1f) return
    val ux = dx / len; val uy = dy / len
    val head = sq * 0.38f
    val start = Offset(a.x + ux * sq * 0.18f, a.y + uy * sq * 0.18f)
    val neck = Offset(b.x - ux * head, b.y - uy * head)
    drawLine(color, start, neck, strokeWidth = sq * 0.15f, cap = StrokeCap.Round)
    val px = -uy; val py = ux
    val path = Path().apply {
        moveTo(b.x, b.y)
        lineTo(neck.x + px * head * 0.55f, neck.y + py * head * 0.55f)
        lineTo(neck.x - px * head * 0.55f, neck.y - py * head * 0.55f)
        close()
    }
    drawPath(path, color)
}

/** Draws a position from FEN. [bestMoveUci] is drawn as an arrow; [lastMoveUci] is highlighted. */
@Composable
fun ChessBoard(
    fen: String,
    flipped: Boolean,
    lastMoveUci: String?,
    bestMoveUci: String?,
    modifier: Modifier = Modifier,
    arrows: List<BoardArrow> = emptyList(),
    marks: List<BoardMark> = emptyList(),
    lastMoveColor: Color = Color(0x66F2D544),
) {
    val measurer = rememberTextMeasurer()
    val cells = ChessSupport.placement(fen)
    Canvas(modifier = modifier.fillMaxWidth().aspectRatio(1f)) {
        val sq = size.width / 8f

        fun topLeft(idx: Int): Offset {
            val file = idx % 8
            val rank = idx / 8
            val x = if (flipped) 7 - file else file
            val y = if (flipped) 7 - rank else rank
            return Offset(x * sq, y * sq)
        }

        for (idx in 0 until 64) {
            val file = idx % 8
            val rank = idx / 8
            drawRect(if ((file + rank) % 2 == 0) LIGHT else DARK, topLeft(idx), Size(sq, sq))
        }

        fun highlight(uci: String?, color: Color) {
            if (uci == null || uci.length < 4) return
            for (s in listOf(uci.substring(0, 2), uci.substring(2, 4))) {
                runCatching { drawRect(color, topLeft(ChessSupport.squareIndex(s)), Size(sq, sq)) }
            }
        }
        highlight(lastMoveUci, lastMoveColor)
        for (m in marks) {
            if (m.square !in 0..63) continue
            val tl = topLeft(m.square)
            drawRect(m.color.copy(alpha = 0.35f), tl, Size(sq, sq))
            drawRect(m.color, tl + Offset(2f, 2f), Size(sq - 4f, sq - 4f), style = Stroke(width = 4f))
        }

        // Coordinates
        val coordStyle = TextStyle(fontSize = 9.sp, color = Color(0xAA222222))
        for (i in 0 until 8) {
            val fileChar = if (flipped) 'h' - i else 'a' + i
            val rankChar = if (flipped) '1' + i else '8' - i
            val bottom = measurer.measure(fileChar.toString(), coordStyle)
            drawText(bottom, topLeft = Offset(i * sq + sq - bottom.size.width - 2f, size.height - bottom.size.height - 1f))
            val left = measurer.measure(rankChar.toString(), coordStyle)
            drawText(left, topLeft = Offset(2f, i * sq + 1f))
        }

        val pieceSize = (sq * 0.82f)
        for (idx in 0 until 64) {
            val ch = cells[idx]
            if (ch == ' ') continue
            val white = ch.isUpperCase()
            val style = TextStyle(
                fontSize = pieceSize.toSp(),
                color = if (white) Color(0xFFFFFFFF) else Color(0xFF15161A),
                shadow = Shadow(if (white) Color(0xFF000000) else Color(0x99FFFFFF), Offset(0f, 0f), 6f),
            )
            val layout = measurer.measure(glyph(ch), style)
            val tl = topLeft(idx)
            drawText(layout, topLeft = Offset(tl.x + (sq - layout.size.width) / 2f, tl.y + (sq - layout.size.height) / 2f))
        }

        for (a in arrows) {
            if (a.from !in 0..63 || a.to !in 0..63) continue
            arrow(topLeft(a.from) + Offset(sq / 2, sq / 2), topLeft(a.to) + Offset(sq / 2, sq / 2), a.color, sq)
        }

        if (bestMoveUci != null && bestMoveUci.length >= 4) {
            runCatching {
                val a = topLeft(ChessSupport.squareIndex(bestMoveUci.substring(0, 2))) + Offset(sq / 2, sq / 2)
                val b = topLeft(ChessSupport.squareIndex(bestMoveUci.substring(2, 4))) + Offset(sq / 2, sq / 2)
                val col = Color(0xCC2BB673)
                drawLine(col, a, b, strokeWidth = sq * 0.16f, cap = StrokeCap.Round)
                drawCircle(col, radius = sq * 0.2f, center = b)
            }
        }
    }
}
