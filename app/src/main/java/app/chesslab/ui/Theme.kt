package app.chesslab.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.chesslab.R

object Ink {
    val black = Color(0xFF000000); val raised = Color(0xFF0D0D0D); val press = Color(0xFF181818); val line = Color(0xFF202020)
    val text = Color(0xFFF2F2F2); val soft = Color(0xFF9E9E9E); val mute = Color(0xFF7A7A7A)
    val gold = Color(0xFFD6B36A); val bad = Color(0xFFE05A5A); val good = Color(0xFF36B37E); val edge = Color(0xFF3A3A3A)
    val winWhite = Color(0xFFEDEBE4); val winDraw = Color(0xFF6B6B6B); val winBlack = Color(0xFF2B2B2B)
    val boardLight = Color(0xFFCFCABC); val boardDark = Color(0xFF7D776A)
}

@OptIn(ExperimentalTextApi::class)
private fun inter(w: Int) = Font(R.font.inter, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
val Inter = FontFamily(inter(400), inter(500), inter(600))
val Serif = FontFamily(Font(R.font.instrument_serif))

@Composable
fun LabTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(primary = Ink.gold, onPrimary = Ink.black, background = Ink.black, surface = Ink.black, onSurface = Ink.text, onBackground = Ink.text, outline = Ink.line, error = Ink.bad),
    content = content,
)

@Composable
fun T(
    text: String, modifier: Modifier = Modifier, size: TextUnit = 14.sp, color: Color = Ink.text, weight: Int = 400,
    lines: Int = Int.MAX_VALUE, align: TextAlign? = null, family: FontFamily = Inter,
) = Text(
    text, modifier, color, size, fontWeight = FontWeight(weight), fontFamily = family, maxLines = lines, overflow = TextOverflow.Ellipsis, textAlign = align,
    style = TextStyle(fontFeatureSettings = "tnum"), lineHeight = size * 1.35f,
)

@Composable
fun Rule(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(1.dp).background(Ink.line))
