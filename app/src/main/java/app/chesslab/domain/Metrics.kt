package app.chesslab.domain

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/** Pure, deterministic calculations from stored engine output (spec §5–§8). */
object Metrics {

    // ---- §5 perspective & expected score -------------------------------------------------

    /** E_player = s × E_white. */
    fun playerPerspective(whitePawns: Double, player: Color): Double = player.sign * whitePawns

    /** Expected score for [player] from a White-perspective candidate. Prefers native WDL. */
    fun expectedScore(c: Candidate, player: Color, cfg: MetricConfig): Es {
        val wdl = c.whiteWdl
        if (wdl != null && wdl.sum > 0) {
            val white = wdl.expectedScore()
            return Es(if (player == Color.WHITE) white else 1.0 - white, EsSource.WDL)
        }
        val white = when (c.whiteScore.kind) {
            ScoreKind.MATE -> when {
                c.whiteScore.value > 0 -> 1.0
                c.whiteScore.value < 0 -> 0.0
                else -> 0.5 // mate 0 without WDL is undefined; terminal positions always carry WDL
            }
            ScoreKind.CP -> cfg.logistic(c.whiteScore.pawns)
        }
        return Es(if (player == Color.WHITE) white else 1.0 - white, EsSource.LOGISTIC)
    }

    /** Expected scores of all candidates for the side to move, sorted rank 1..N. */
    fun candidateEs(a: PositionAnalysis, cfg: MetricConfig): List<Es> =
        a.candidates.sortedBy { it.rank }.map { expectedScore(it, a.sideToMove, cfg) }

    // ---- §6 move loss, accuracy, labels --------------------------------------------------

    fun lossEs(esBest: Double, esPlayed: Double): Double = max(0.0, esBest - esPlayed)

    /** CPL in centipawns; null if either side is a mate score (spec §6). */
    fun cpl(best: Candidate, postTop: Candidate, player: Color): Double? {
        if (best.whiteScore.kind != ScoreKind.CP || postTop.whiteScore.kind != ScoreKind.CP) return null
        val eBest = playerPerspective(best.whiteScore.pawns, player)
        val ePlayed = playerPerspective(postTop.whiteScore.pawns, player)
        return max(0.0, eBest - ePlayed) * 100.0
    }

    fun moveAccuracy(lossEs: Double, cfg: MetricConfig): Double =
        100.0 * (1.0 - lossEs.coerceIn(0.0, 1.0)).pow(cfg.accuracyQ)

    fun label(lossEs: Double, playedIsTop: Boolean, cfg: MetricConfig): MoveLabel = when {
        playedIsTop -> MoveLabel.BEST
        lossEs <= cfg.excellentMax -> MoveLabel.EXCELLENT
        lossEs <= cfg.goodMax -> MoveLabel.GOOD
        lossEs <= cfg.inaccuracyMax -> MoveLabel.INACCURACY
        lossEs <= cfg.mistakeMax -> MoveLabel.MISTAKE
        else -> MoveLabel.BLUNDER
    }

    // ---- §7 candidate spread & entropy ---------------------------------------------------

    fun candidateSpread(es: List<Es>): Double? =
        if (es.size < 2) null else es.maxOf { it.value } - es.minOf { it.value }

    /** ES_1 − ES_2 for candidates sorted best-to-worst for the side to move. */
    fun topTwoGap(es: List<Es>): Double? =
        if (es.size < 2) null else es[0].value - es[1].value

    /** Normalised candidate-choice dispersion in [0,1]; NOT an engine policy prior. */
    fun candidateEntropy(es: List<Es>, cfg: MetricConfig): Double? {
        if (es.size < 2) return null
        val m = es.maxOf { it.value }
        val raw = es.map { exp(cfg.entropyBeta * (it.value - m)) }
        val z = raw.sum()
        val p = raw.map { it / z }
        val h = -p.sumOf { if (it > 0) it * ln(it) else 0.0 }
        return h / ln(es.size.toDouble())
    }

    // ---- §8 sharpness proxy A ------------------------------------------------------------

    /** 100 × population STDEV of candidate expected scores. Null when MultiPV < 2. */
    fun sharpnessA(a: PositionAnalysis, cfg: MetricConfig): Double? {
        val es = candidateEs(a, cfg).map { it.value }
        if (es.size < 2) return null
        val mean = es.average()
        val variance = es.sumOf { (it - mean) * (it - mean) } / es.size
        return 100.0 * sqrt(variance)
    }

    fun sharpnessARange(a: PositionAnalysis, cfg: MetricConfig): Double? =
        candidateSpread(candidateEs(a, cfg))?.let { it * 100.0 }

    /** Delta is only defined when both positions use the same budget/options (spec §8.3). */
    fun deltaSharpness(before: PositionAnalysis, after: PositionAnalysis, cfg: MetricConfig): Double? {
        if (before.budgetKey != after.budgetKey || before.engineVersion != after.engineVersion) return null
        val b = sharpnessA(before, cfg) ?: return null
        val a = sharpnessA(after, cfg) ?: return null
        return a - b
    }

    fun positionEsSource(a: PositionAnalysis, cfg: MetricConfig): EsSource =
        if (candidateEs(a, cfg).all { it.source == EsSource.WDL }) EsSource.WDL else EsSource.LOGISTIC
}
