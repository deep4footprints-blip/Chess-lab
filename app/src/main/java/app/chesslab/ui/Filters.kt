package app.chesslab.ui

import app.chesslab.data.GameEntity
import app.chesslab.data.userScore

data class GameFilters(
    /** "WHITE" / "BLACK" or null for both. */
    val color: String? = null,
    val rated: Boolean? = null,
    val speed: String? = null,
    /** "W", "D", "L" or null. */
    val result: String? = null,
    val query: String = "",
    val sinceDays: Int? = null,
)

fun GameEntity.matches(f: GameFilters, nowMs: Long): Boolean {
    if (f.color != null && userColor != f.color) return false
    if (f.rated != null && rated != f.rated) return false
    if (f.speed != null && speed != f.speed) return false
    if (f.result != null) {
        val s = when (userScore()) {
            1.0 -> "W"
            0.5 -> "D"
            0.0 -> "L"
            else -> "?"
        }
        if (s != f.result) return false
    }
    if (f.sinceDays != null && playedAtUtc < nowMs - f.sinceDays * 86_400_000L) return false
    val q = f.query.trim().lowercase()
    if (q.isNotEmpty()) {
        val hay = listOfNotNull(white, black, openingName, eco).joinToString(" ").lowercase()
        if (!hay.contains(q)) return false
    }
    return true
}
