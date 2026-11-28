package app.chesslab.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhaseClockStatsTest {
    private val cfg = MetricConfig()

    @Test fun phaseDetection() {
        assertEquals(GamePhase.OPENING, Phase.fromFen("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"))
        // move 25 with queens on: middlegame
        assertEquals(GamePhase.MIDDLEGAME, Phase.fromFen("r2q1rk1/pp2bppp/2n1pn2/3p4/3P4/2NBPN2/PP3PPP/R2Q1RK1 w - - 0 25"))
        // K+P vs K, move 40: endgame
        assertEquals(GamePhase.ENDGAME, Phase.fromFen("8/8/4k3/8/8/4K3/4P3/8 w - - 0 40"))
        // no queens, rooks and minors: 2R+2R+... = 5*4+3*2 = 26 -> endgame
        assertEquals(GamePhase.ENDGAME, Phase.fromFen("2r2rk1/pp3ppp/8/8/8/8/PP3PPP/2R2RK1 w - - 0 30"))
        // Early queen trade must not be called endgame (move number alone is not used)
        assertEquals(GamePhase.MIDDLEGAME, Phase.fromFen("r1b1kb1r/pppp1ppp/2n2n2/8/3PP3/2N2N2/PPP2PPP/R1B1KB1R w KQkq - 0 12"))
    }

    @Test fun moveTimeAccountsForIncrement() {
        // Initial 180s + 2s increment. White's first move: before = 18000cs, after = 17900cs (spent 3s, +2s inc)
        val clocks = listOf(17900, 17950, 17800)
        assertEquals(18000, ClockUtil.before(clocks, 1, 180))
        assertEquals(18000, ClockUtil.before(clocks, 2, 180))
        assertEquals(17900, ClockUtil.before(clocks, 3, 180))
        assertEquals(17800, ClockUtil.after(clocks, 3))
        assertEquals(300, ClockUtil.moveTimeCs(18000, 17900, 2))
        assertEquals(250, ClockUtil.moveTimeCs(18000, 17950, 2))
        assertEquals(0, ClockUtil.moveTimeCs(100, 400, 0)) // clamped, never negative
    }

    @Test fun missingClocksAreNeverInvented() {
        assertNull(ClockUtil.before(emptyList(), 1, 180))
        assertNull(ClockUtil.moveTimeCs(null, 100, 0))
        assertNull(ClockUtil.moveTimeCs(100, null, 0))
        assertFalse(ClockUtil.isTimeTrouble(null, 180, cfg))
    }

    @Test fun timeTroubleThresholdScalesWithBaseTime() {
        // bullet 60s: min(15s, 6s) = 6s
        assertTrue(ClockUtil.isTimeTrouble(500, 60, cfg))
        assertFalse(ClockUtil.isTimeTrouble(700, 60, cfg))
        // rapid 600s: min(15s, 60s) = 15s
        assertTrue(ClockUtil.isTimeTrouble(1400, 600, cfg))
        assertFalse(ClockUtil.isTimeTrouble(1600, 600, cfg))
    }

    private fun mv(ply: Int, loss: Double, label: MoveLabel, delta: Double? = null, cpl: Double? = null, es: Double = 0.5) = MoveMetric(
        ply, Color.WHITE, "a", "b", es, es - loss, EsSource.WDL, loss, cpl, Metrics.moveAccuracy(loss, MetricConfig()), label,
        null, null, 0.0, delta, null, null, GamePhase.MIDDLEGAME, false,
    )

    private fun rec(id: String, score: Double, moves: List<MoveMetric>) =
        GameRecord(id, Color.WHITE, score, "blitz", true, "C20", "King's Pawn", 1_000L, 0, moves)

    @Test fun gameWeightedAndMoveWeightedAccuracyDiffer() {
        val short = rec("s", 1.0, listOf(mv(1, 0.0, MoveLabel.BEST))) // accuracy 100, 1 move
        val long = rec("l", 0.0, List(9) { mv(2 * it + 1, 0.2, MoveLabel.BLUNDER) }) // accuracy 64, 9 moves
        val a = Stats.aggregate(listOf(short, long), cfg)
        assertEquals(82.0, a.meanGameAccuracy!!, 1e-9)
        assertEquals((100.0 + 9 * 64.0) / 10.0, a.meanMoveAccuracy!!, 1e-9)
        assertEquals(10, a.moves)
        assertEquals(0.9, a.blunderRate!!, 1e-9)
        assertEquals(0.5, a.winRateDecisive!!, 1e-9)
        assertEquals(0.5, a.scorePct!!, 1e-9)
    }

    @Test fun emptyDataIsNullNotZero() {
        val a = Stats.aggregate(emptyList(), cfg)
        assertNull(a.meanGameAccuracy)
        assertNull(a.avgCpl)
        assertNull(a.winRateDecisive)
        assertNull(a.conversion.value)
        assertNull(a.timeTroubleErrorRate)
    }

    @Test fun sharpnessRatesUseOnlyMovesWithDelta() {
        val moves = listOf(
            mv(1, 0.0, MoveLabel.BEST, delta = 10.0), mv(3, 0.0, MoveLabel.BEST, delta = -10.0),
            mv(5, 0.0, MoveLabel.BEST, delta = 0.5), mv(7, 0.0, MoveLabel.BEST, delta = null),
        )
        val a = Stats.aggregate(listOf(rec("g", 1.0, moves)), cfg)
        assertEquals(3, a.sharpnessMoves)
        assertEquals(1.0 / 3, a.sharpnessCreationRate!!, 1e-9)
        assertEquals(1.0 / 3, a.sharpnessReductionRate!!, 1e-9)
        assertEquals((10.0 - 10.0 + 0.5) / 3, a.netSharpnessChange!!, 1e-9)
        assertEquals(10.5 / 3, a.meanSharpnessCreated!!, 1e-9)
    }

    @Test fun conversionAndSaveRates() {
        val winning = rec("w", 1.0, listOf(mv(1, 0.0, MoveLabel.BEST, es = 0.9)))
        val thrown = rec("t", 0.5, listOf(mv(1, 0.0, MoveLabel.BEST, es = 0.9)))
        val worseSaved = rec("s", 0.5, listOf(mv(1, 0.0, MoveLabel.BEST, es = 0.1)))
        val worseLost = rec("l", 0.0, listOf(mv(1, 0.0, MoveLabel.BEST, es = 0.1)))
        val a = Stats.aggregate(listOf(winning, thrown, worseSaved, worseLost), cfg)
        assertEquals(Ratio(1, 2), a.conversion)
        assertEquals(Ratio(1, 2), a.save)
    }

    @Test fun cplAverageUsesOnlyComparableMoves() {
        val a = Stats.aggregate(listOf(rec("g", 1.0, listOf(mv(1, 0.0, MoveLabel.BEST, cpl = 10.0), mv(3, 0.0, MoveLabel.BEST, cpl = null)))), cfg)
        assertEquals(10.0, a.avgCpl!!, 1e-9)
        assertEquals(1, a.cplMoves)
    }

    @Test fun timeTroubleErrorRateOnlyForClockedGames() {
        val moves = listOf(mv(1, 0.0, MoveLabel.BEST), mv(3, 0.2, MoveLabel.BLUNDER), mv(5, 0.0, MoveLabel.BEST))
        val withClocks = GameRecord("c", Color.WHITE, 0.0, "blitz", true, null, null, 0L, null, moves, setOf(3, 5), hasClocks = true)
        val noClocks = rec("n", 0.0, moves)
        val a = Stats.aggregate(listOf(withClocks, noClocks), cfg)
        assertEquals(2, a.timeTroubleMoves)
        assertEquals(0.5, a.timeTroubleErrorRate!!, 1e-9)
    }
}
