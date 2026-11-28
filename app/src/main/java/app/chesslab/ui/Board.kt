package app.chesslab.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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

/** Draws a position from FEN. [bestMoveUci] is drawn as an arrow; [lastMoveUci] is highlighted. */
@Composable
fun ChessBoard(
    fen: String,
    flipped: Boolean,
    lastMoveUci: String?,
    bestMoveUci: String?,
    modifier: Modifier = Modifier,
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
        highlight(lastMoveUci, Color(0x66F2D544))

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
