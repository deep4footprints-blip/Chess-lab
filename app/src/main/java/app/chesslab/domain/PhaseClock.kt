package app.chesslab.domain

/** Documented, configurable thresholds for the baseline phase detector (spec §10.1). */
data class PhaseConfig(
    /** Opening only while the move number is small AND material is still near the start. */
    val openingMaxFullmove: Int = 10,
    val openingMinNonPawnMaterial: Int = 50,
    /** Endgame when combined non-pawn material (Q9 R5 B3 N3, both sides) is at or below this. */
    val endgameMaxNonPawnMaterial: Int = 26,
    /** Or when there are no queens and combined non-pawn material is at or below this. */
    val endgameNoQueensMaxNonPawnMaterial: Int = 34,
)

object Phase {
    fun fromFen(fen: String, cfg: PhaseConfig = PhaseConfig()): GamePhase {
        val fields = fen.trim().split(' ')
        val board = fields[0]
        val fullmove = fields.getOrNull(5)?.toIntOrNull() ?: 1
        var material = 0
        var queens = 0
        for (ch in board) {
            when (ch.lowercaseChar()) {
                'q' -> { material += 9; queens++ }
                'r' -> material += 5
                'b', 'n' -> material += 3
            }
        }
        return when {
            material <= cfg.endgameMaxNonPawnMaterial -> GamePhase.ENDGAME
            queens == 0 && material <= cfg.endgameNoQueensMaxNonPawnMaterial -> GamePhase.ENDGAME
            fullmove <= cfg.openingMaxFullmove && material >= cfg.openingMinNonPawnMaterial -> GamePhase.OPENING
            else -> GamePhase.MIDDLEGAME
        }
    }
}

/** Clock helpers for Lichess `clocks` (centiseconds remaining after each ply, spec §10.2). */
object ClockUtil {
    /** Clock of the mover just before ply [ply] (1-based), or null when annotations are missing. */
    fun before(clocksCs: List<Int>, ply: Int, initialSec: Int?): Int? {
        if (clocksCs.isEmpty()) return null
        return if (ply <= 2) initialSec?.let { it * 100 } else clocksCs.getOrNull(ply - 3)
    }

    fun after(clocksCs: List<Int>, ply: Int): Int? = clocksCs.getOrNull(ply - 1)

    /** MoveTime = ClockBefore − ClockAfter + increment. Never invented when data is absent. */
    fun moveTimeCs(before: Int?, after: Int?, incrementSec: Int?): Int? {
        if (before == null || after == null) return null
        return (before - after + (incrementSec ?: 0) * 100).coerceAtLeast(0)
    }

    fun isTimeTrouble(remainingCs: Int?, initialSec: Int?, cfg: MetricConfig): Boolean {
        if (remainingCs == null || initialSec == null || initialSec <= 0) return false
        val limitCs = minOf(cfg.timeTroubleSeconds * 100.0, initialSec * 100.0 * cfg.timeTroubleFraction)
        return remainingCs < limitCs
    }
}
