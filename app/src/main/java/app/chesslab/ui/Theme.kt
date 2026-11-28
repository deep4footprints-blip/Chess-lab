package app.chesslab.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import app.chesslab.domain.MoveLabel

private val scheme = darkColorScheme(
    primary = Color(0xFF7FB0FF),
    onPrimary = Color(0xFF00172F),
    secondary = Color(0xFFC9B27C),
    background = Color(0xFF000000),
    onBackground = Color(0xFFEDEDED),
    surface = Color(0xFF0C0C0E),
    onSurface = Color(0xFFEDEDED),
    surfaceVariant = Color(0xFF1A1B1F),
    onSurfaceVariant = Color(0xFFB4B6BD),
    error = Color(0xFFFF6B6B),
    outline = Color(0xFF3A3C43),
)

@Composable
fun ChessLabTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}

object LabelColors {
    fun of(label: MoveLabel): Color = when (label) {
        MoveLabel.BEST -> Color(0xFF5BD18B)
        MoveLabel.EXCELLENT -> Color(0xFF8BD17C)
        MoveLabel.GOOD -> Color(0xFFB8C97A)
        MoveLabel.INACCURACY -> Color(0xFFE8C14A)
        MoveLabel.MISTAKE -> Color(0xFFF0902F)
        MoveLabel.BLUNDER -> Color(0xFFF0564A)
    }

    fun of(name: String?): Color = name?.let { runCatching { of(MoveLabel.valueOf(it)) }.getOrNull() } ?: Color(0xFF777B85)
}
