package app.chesslab.domain

import kotlin.math.exp

/** Side of the board. All stored engine scores use [WHITE] perspective (spec §5.1). */
enum class Color {
    WHITE, BLACK;

    val sign: Int get() = if (this == WHITE) 1 else -1
    fun opposite(): Color = if (this == WHITE) BLACK else WHITE
}

enum class ScoreKind { CP, MATE }

/**
 * Engine score in a fixed perspective (documented at each use).
 * CP: centipawns. MATE: distance in full moves, positive = perspective side delivers mate.
 * Mate is never treated as ordinary centipawns.
 */
data class Score(val kind: ScoreKind, val value: Int) {
    fun flip(): Score = Score(kind, -value)
    val pawns: Double get() = value / 100.0
}

/** Win/draw/loss in permille as reported by UCI_ShowWDL. */
data class Wdl(val w: Int, val d: Int, val l: Int) {
    val sum: Int get() = w + d + l
    fun flip(): Wdl = Wdl(l, d, w)

    /** ES = W + 0.5 D, normalised so rounding in the engine output cannot push it outside [0,1]. */
    fun expectedScore(): Double {
        val s = sum
        require(s > 0) { "WDL sums to zero" }
        return (w + 0.5 * d) / s
    }
}

enum class EsSource { WDL, LOGISTIC }

/** Expected score in [0,1] plus the model that produced it (never mix silently, spec §5.3). */
data class Es(val value: Double, val source: EsSource)

/** One MultiPV line. Score/WDL are stored from WHITE's perspective. */
data class Candidate(
    val rank: Int,
    val uci: String,
    val pv: List<String>,
    val whiteScore: Score,
    val whiteWdl: Wdl?,
    val depth: Int,
    val selDepth: Int,
    val nodes: Long,
    val timeMs: Long,
)

data class PositionAnalysis(
    val fen: String,
    val sideToMove: Color,
    val candidates: List<Candidate>,
    /** Identifies the search budget + options; positions are only compared when equal. */
    val budgetKey: String,
    val engineVersion: String,
) {
    val top: Candidate? get() = candidates.minByOrNull { it.rank }
}

enum class MoveLabel(val display: String) {
    BEST("Best"),
    EXCELLENT("Excellent"),
    GOOD("Good"),
    INACCURACY("Inaccuracy"),
    MISTAKE("Mistake"),
    BLUNDER("Blunder"),
}

enum class GamePhase { OPENING, MIDDLEGAME, ENDGAME }

/** All tunable constants, versioned. Defaults are Chess Lab proposals, not universal truths. */
data class MetricConfig(
    val version: String = "cl-metrics-1",
    /** Logistic fallback steepness; display approximation only (spec §5.3). */
    val logisticK: Double = 1.5,
    /** Accuracy exponent q (spec §6.2). */
    val accuracyQ: Double = 2.0,
    val excellentMax: Double = 0.005,
    val goodMax: Double = 0.015,
    val inaccuracyMax: Double = 0.04,
    val mistakeMax: Double = 0.10,
    /** Candidate entropy temperature (spec §7.2). Calibration parameter. */
    val entropyBeta: Double = 10.0,
    /** |ΔSharpness| (points) needed to count as creation/reduction. */
    val sharpnessDeltaThreshold: Double = 2.0,
    val clearlyWinningEs: Double = 0.80,
    val clearlyWorseEs: Double = 0.20,
    /** Top-two gap at/above which a position is an "only move" critical moment. */
    val onlyMoveGap: Double = 0.15,
    /** Time trouble: remaining time below min(abs seconds, fraction of initial time). */
    val timeTroubleSeconds: Int = 15,
    val timeTroubleFraction: Double = 0.10,
) {
    fun logistic(pawns: Double): Double = 1.0 / (1.0 + exp(-logisticK * pawns))
}

/** Per-move result (spec §13 MoveMetrics). */
data class MoveMetric(
    val ply: Int,
    val player: Color,
    val playedUci: String,
    val bestUci: String,
    val esBest: Double,
    val esPlayed: Double,
    val esSource: EsSource,
    val lossEs: Double,
    /** Null for mate transitions or when scores are not comparable. */
    val cpl: Double?,
    val accuracy: Double,
    val label: MoveLabel,
    /** 1-based rank of the played move among stored candidates, if present. */
    val playedRank: Int?,
    val sharpnessBefore: Double?,
    val sharpnessAfter: Double?,
    /** Null when before/after budgets differ or MultiPV < 2. */
    val deltaSharpness: Double?,
    val topTwoGapBefore: Double?,
    val candidateSpreadBefore: Double?,
    val phase: GamePhase,
    val isMateTransition: Boolean,
)
