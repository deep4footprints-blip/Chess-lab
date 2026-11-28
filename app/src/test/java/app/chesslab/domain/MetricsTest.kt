package app.chesslab.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetricsTest {
    private val cfg = MetricConfig()
    private val eps = 1e-9

    @Test fun wdlExpectedScoreAndBlackInversion() {
        val c = cand(1, "e2e4", 0.6)
        assertEquals(0.6, Metrics.expectedScore(c, Color.WHITE, cfg).value, eps)
        assertEquals(0.4, Metrics.expectedScore(c, Color.BLACK, cfg).value, eps)
        assertEquals(EsSource.WDL, Metrics.expectedScore(c, Color.WHITE, cfg).source)
        // W+0.5D with a draw component
        assertEquals(0.5, Wdl(300, 400, 300).expectedScore(), eps)
        assertEquals(0.7, Wdl(500, 400, 100).expectedScore(), eps)
        assertEquals(Wdl(100, 400, 500), Wdl(500, 400, 100).flip())
    }

    @Test fun wdlThatDoesNotSumTo1000IsNormalised() {
        assertEquals(0.5, Wdl(499, 0, 499).expectedScore(), eps)
    }

    @Test fun logisticFallbackIsLabelledApproximation() {
        val c = cand(1, "e2e4", 0.0, cp = 100, withWdl = false)
        val es = Metrics.expectedScore(c, Color.WHITE, cfg)
        assertEquals(EsSource.LOGISTIC, es.source)
        assertEquals(1.0 / (1.0 + Math.exp(-1.5)), es.value, eps)
        assertEquals(1.0 - es.value, Metrics.expectedScore(c, Color.BLACK, cfg).value, eps)
        assertEquals(0.5, Metrics.expectedScore(cand(1, "a", 0.0, cp = 0, withWdl = false), Color.WHITE, cfg).value, eps)
    }

    @Test fun mateWithoutWdlMapsToBoundsFromTheRightPerspective() {
        val whiteMates = cand(1, "a", 0.0, mate = 3, withWdl = false)
        assertEquals(1.0, Metrics.expectedScore(whiteMates, Color.WHITE, cfg).value, eps)
        assertEquals(0.0, Metrics.expectedScore(whiteMates, Color.BLACK, cfg).value, eps)
        val blackMates = cand(1, "a", 0.0, mate = -2, withWdl = false)
        assertEquals(0.0, Metrics.expectedScore(blackMates, Color.WHITE, cfg).value, eps)
    }

    @Test fun moveAccuracyTableFromSpec() {
        val expected = mapOf(0.0 to 100.0, 0.01 to 98.01, 0.05 to 90.25, 0.10 to 81.0, 0.20 to 64.0, 0.40 to 36.0)
        for ((loss, acc) in expected) assertEquals("loss=$loss", acc, Metrics.moveAccuracy(loss, cfg), 1e-9)
    }

    @Test fun labelBoundaries() {
        fun l(x: Double) = Metrics.label(x, false, cfg)
        assertEquals(MoveLabel.EXCELLENT, l(0.0))
        assertEquals(MoveLabel.EXCELLENT, l(0.005))
        assertEquals(MoveLabel.GOOD, l(0.0050001))
        assertEquals(MoveLabel.GOOD, l(0.015))
        assertEquals(MoveLabel.INACCURACY, l(0.0150001))
        assertEquals(MoveLabel.INACCURACY, l(0.04))
        assertEquals(MoveLabel.MISTAKE, l(0.0400001))
        assertEquals(MoveLabel.MISTAKE, l(0.10))
        assertEquals(MoveLabel.BLUNDER, l(0.1000001))
        assertEquals(MoveLabel.BEST, Metrics.label(0.3, true, cfg))
    }

    @Test fun lossIsClampedAtZero() {
        assertEquals(0.0, Metrics.lossEs(0.5, 0.6), eps)
        assertEquals(0.1, Metrics.lossEs(0.6, 0.5), eps)
    }

    @Test fun cplSignConventionForWhiteAndBlack() {
        // White to move: best line +0.50, after the played move the top line is -0.30 (white perspective)
        val best = cand(1, "a", 0.0, cp = 50)
        val post = cand(1, "b", 0.0, cp = -30)
        assertEquals(80.0, Metrics.cpl(best, post, Color.WHITE)!!, 1e-9)
        // Black to move: best line is -0.50 (good for black), after played move +0.30 (white perspective)
        val bestB = cand(1, "a", 0.0, cp = -50)
        val postB = cand(1, "b", 0.0, cp = 30)
        assertEquals(80.0, Metrics.cpl(bestB, postB, Color.BLACK)!!, 1e-9)
        // Black "gaining" relative to best is clamped to 0
        assertEquals(0.0, Metrics.cpl(cand(1, "a", 0.0, cp = -50), cand(1, "b", 0.0, cp = -80), Color.BLACK)!!, 1e-9)
    }

    @Test fun cplIsNullForMateTransitions() {
        assertNull(Metrics.cpl(cand(1, "a", 1.0, mate = 3), cand(1, "b", 0.0, cp = 100), Color.WHITE))
        assertNull(Metrics.cpl(cand(1, "a", 0.0, cp = 100), cand(1, "b", 0.0, mate = -3), Color.WHITE))
    }

    @Test fun spreadGapAndSharpnessFromCandidateEs() {
        val a = pa(Color.WHITE, cand(1, "a", 0.6), cand(2, "b", 0.5), cand(3, "c", 0.4))
        val es = Metrics.candidateEs(a, cfg)
        assertEquals(0.2, Metrics.candidateSpread(es)!!, eps)
        assertEquals(0.1, Metrics.topTwoGap(es)!!, eps)
        // population stdev of {0.6,0.5,0.4} = sqrt(0.02/3)
        assertEquals(100.0 * Math.sqrt(0.02 / 3.0), Metrics.sharpnessA(a, cfg)!!, 1e-9)
        assertEquals(20.0, Metrics.sharpnessARange(a, cfg)!!, 1e-9)
    }

    @Test fun sharpnessIsPerspectiveInvariant() {
        val w = pa(Color.WHITE, cand(1, "a", 0.6), cand(2, "b", 0.4))
        val b = pa(Color.BLACK, cand(1, "a", 0.4), cand(2, "b", 0.6))
        assertEquals(Metrics.sharpnessA(w, cfg)!!, Metrics.sharpnessA(b, cfg)!!, 1e-9)
    }

    @Test fun sharpnessNeedsAtLeastTwoCandidates() {
        assertNull(Metrics.sharpnessA(pa(Color.WHITE, cand(1, "a", 0.6)), cfg))
        assertNull(Metrics.candidateSpread(emptyList()))
    }

    @Test fun deltaSharpnessRequiresSameBudgetAndEngine() {
        val before = pa(Color.WHITE, cand(1, "a", 0.5), cand(2, "b", 0.5))
        val after = pa(Color.BLACK, cand(1, "a", 0.9), cand(2, "b", 0.1))
        val d = Metrics.deltaSharpness(before, after, cfg)
        assertNotNull(d)
        assertEquals(40.0, d!!, 1e-9)
        val differentBudget = pa(Color.BLACK, cand(1, "a", 0.9), cand(2, "b", 0.1), budget = "d20")
        assertNull(Metrics.deltaSharpness(before, differentBudget, cfg))
    }

    @Test fun entropyBounds() {
        val equal = Metrics.candidateEntropy(listOf(Es(0.5, EsSource.WDL), Es(0.5, EsSource.WDL), Es(0.5, EsSource.WDL)), cfg)!!
        assertEquals(1.0, equal, 1e-9)
        val dominated = Metrics.candidateEntropy(listOf(Es(0.9, EsSource.WDL), Es(0.1, EsSource.WDL), Es(0.1, EsSource.WDL)), cfg)!!
        assertTrue(dominated < 0.1)
        assertNull(Metrics.candidateEntropy(listOf(Es(0.5, EsSource.WDL)), cfg))
    }
}
