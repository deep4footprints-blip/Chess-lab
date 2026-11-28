package app.chesslab.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoveAnalyzerTest {
    private val cfg = MetricConfig()
    private val eps = 1e-9

    private fun input(ply: Int, mover: Color, uci: String) = PlyInput(ply, mover, uci, GamePhase.MIDDLEGAME)

    @Test fun whiteBlunderIsMeasuredFromWhitesPerspective() {
        // White to move, best e2e4 keeps 0.60; played d2d4 leaves Black (to move) best line at white ES 0.35
        val pre = pa(Color.WHITE, cand(1, "e2e4", 0.60, cp = 50), cand(2, "g1f3", 0.58, cp = 40), cand(3, "d2d4", 0.57, cp = 35))
        val post = pa(Color.BLACK, cand(1, "e7e5", 0.35, cp = -150))
        val m = MoveAnalyzer.analyzePly(input(1, Color.WHITE, "b1a3"), pre, post, cfg)!!
        assertEquals(0.60, m.esBest, eps)
        assertEquals(0.35, m.esPlayed, eps)
        assertEquals(0.25, m.lossEs, eps)
        assertEquals(MoveLabel.BLUNDER, m.label)
        assertEquals(200.0, m.cpl!!, 1e-9)
        assertEquals(100.0 * 0.75 * 0.75, m.accuracy, 1e-9)
        assertNull(m.playedRank)
    }

    @Test fun blackMoveUsesBlackPerspective() {
        // Black to move; white-perspective ES 0.30 means black has 0.70. Best keeps 0.70, played drops it to 0.60
        val pre = pa(Color.BLACK, cand(1, "e7e5", 0.30, cp = -60), cand(2, "c7c5", 0.35, cp = -40))
        val post = pa(Color.WHITE, cand(1, "g1f3", 0.40, cp = 20))
        val m = MoveAnalyzer.analyzePly(input(2, Color.BLACK, "a7a6"), pre, post, cfg)!!
        assertEquals(0.70, m.esBest, eps)
        assertEquals(0.60, m.esPlayed, eps)
        assertEquals(0.10, m.lossEs, 1e-12)
        assertEquals(80.0, m.cpl!!, 1e-9)
    }

    @Test fun playedTopMoveIsBestWithZeroLossEvenIfPostSearchDisagrees() {
        val pre = pa(Color.WHITE, cand(1, "e2e4", 0.60, cp = 50), cand(2, "d2d4", 0.55, cp = 30))
        val post = pa(Color.BLACK, cand(1, "e7e5", 0.50, cp = 0)) // noisy: would suggest 0.10 loss
        val m = MoveAnalyzer.analyzePly(input(1, Color.WHITE, "e2e4"), pre, post, cfg)!!
        assertEquals(MoveLabel.BEST, m.label)
        assertEquals(0.0, m.lossEs, eps)
        assertEquals(100.0, m.accuracy, eps)
        assertEquals(0.0, m.cpl!!, eps)
        assertEquals(1, m.playedRank)
    }

    @Test fun equivalentSecondCandidateIsNotPenalisedForSearchNoise() {
        val pre = pa(Color.WHITE, cand(1, "e2e4", 0.600, cp = 50), cand(2, "d2d4", 0.598, cp = 49))
        val post = pa(Color.BLACK, cand(1, "e7e5", 0.560, cp = 10)) // noise: loss 0.04 from post-eval
        val m = MoveAnalyzer.analyzePly(input(1, Color.WHITE, "d2d4"), pre, post, cfg)!!
        assertEquals(0.002, m.lossEs, 1e-9)
        assertEquals(MoveLabel.EXCELLENT, m.label)
        assertEquals(2, m.playedRank)
    }

    @Test fun mateTransitionHasNoCplButStillGetsExpectedScoreLoss() {
        val pre = pa(Color.WHITE, cand(1, "d1h5", 1.0, mate = 3))
        val post = pa(Color.BLACK, cand(1, "e7e5", 0.50, cp = 0))
        val m = MoveAnalyzer.analyzePly(input(1, Color.WHITE, "a2a3"), pre, post, cfg)!!
        assertNull(m.cpl)
        assertTrue(m.isMateTransition)
        assertEquals(MoveLabel.BLUNDER, m.label)
    }

    @Test fun deltaSharpnessOnlyWhenBudgetsMatch() {
        val pre = pa(Color.WHITE, cand(1, "a", 0.5), cand(2, "b", 0.5), budget = "d16")
        val sameBudget = pa(Color.BLACK, cand(1, "c", 0.8), cand(2, "d", 0.2), budget = "d16")
        val other = pa(Color.BLACK, cand(1, "c", 0.8), cand(2, "d", 0.2), budget = "d20")
        val a = MoveAnalyzer.analyzePly(input(1, Color.WHITE, "a"), pre, sameBudget, cfg)!!
        val b = MoveAnalyzer.analyzePly(input(1, Color.WHITE, "a"), pre, other, cfg)!!
        assertEquals(30.0, a.deltaSharpness!!, 1e-9)
        assertEquals(0.0, a.sharpnessBefore!!, 1e-9)
        assertNull(b.deltaSharpness)
        assertEquals(30.0, b.sharpnessAfter!!, 1e-9)
    }

    @Test fun analyzeGameSkipsMissingAnalyses() {
        val a0 = pa(Color.WHITE, cand(1, "e2e4", 0.5))
        val a1 = pa(Color.BLACK, cand(1, "e7e5", 0.5))
        val out = MoveAnalyzer.analyzeGame(
            listOf(input(1, Color.WHITE, "e2e4"), input(2, Color.BLACK, "e7e5")),
            listOf(a0, a1, null), cfg,
        )
        assertEquals(2, out.size)
        assertTrue(out[0] != null)
        assertNull(out[1])
    }

    @Test fun criticalMomentsAreMistakesBlundersAndMissedOnlyMoves() {
        fun mm(ply: Int, loss: Double, gap: Double?, best: Boolean = false) = MoveMetric(
            ply, Color.WHITE, "a", "b", 0.5, 0.5 - loss, EsSource.WDL, loss, null, 0.0,
            Metrics.label(loss, best, cfg), null, null, null, null, gap, null, GamePhase.MIDDLEGAME, false,
        )
        val out = MoveAnalyzer.criticalMoments(
            listOf(mm(1, 0.01, null), mm(3, 0.12, null), mm(5, 0.02, 0.30), mm(7, 0.06, null), mm(9, 0.0, 0.5, best = true)), cfg,
        )
        assertEquals(listOf(3, 7, 5), out.map { it.ply })
    }
}
