package app.chesslab.engine

import app.chesslab.domain.Color
import app.chesslab.domain.Score
import app.chesslab.domain.ScoreKind
import app.chesslab.domain.Wdl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UciParserTest {
    private val line1 = "info depth 18 seldepth 26 multipv 1 score cp 33 wdl 120 840 40 nodes 123456 nps 1500000 hashfull 12 tbhits 0 time 82 pv e2e4 e7e5 g1f3 b8c6"
    private val line2 = "info depth 18 seldepth 24 multipv 2 score cp 25 wdl 100 850 50 nodes 123456 nps 1500000 hashfull 12 tbhits 0 time 82 pv d2d4 d7d5"

    @Test fun parsesFullInfoLine() {
        val i = UciParser.parseInfo(line1)!!
        assertEquals(18, i.depth)
        assertEquals(26, i.selDepth)
        assertEquals(1, i.multiPv)
        assertEquals(Score(ScoreKind.CP, 33), i.score)
        assertEquals(Wdl(120, 840, 40), i.wdl)
        assertEquals(123456L, i.nodes)
        assertEquals(1500000L, i.nps)
        assertEquals(82L, i.timeMs)
        assertEquals(listOf("e2e4", "e7e5", "g1f3", "b8c6"), i.pv)
        assertEquals(Bound.EXACT, i.bound)
    }

    @Test fun parsesMateAndBounds() {
        val m = UciParser.parseInfo("info depth 10 seldepth 12 multipv 1 score mate -3 nodes 10 nps 10 time 1 pv h7h8")!!
        assertEquals(Score(ScoreKind.MATE, -3), m.score)
        val b = UciParser.parseInfo("info depth 10 multipv 1 score cp 50 lowerbound nodes 10 time 1 pv e2e4")!!
        assertEquals(Bound.LOWER, b.bound)
        val u = UciParser.parseInfo("info depth 10 multipv 1 score cp -50 upperbound nodes 10 time 1 pv e2e4")!!
        assertEquals(Bound.UPPER, u.bound)
    }

    @Test fun ignoresNonScoreLines() {
        assertNull(UciParser.parseInfo("info string NNUE evaluation using nn-1111cefa1111.nnue"))
        assertNull(UciParser.parseInfo("info depth 5 currmove e2e4 currmovenumber 1"))
        assertNull(UciParser.parseInfo("bestmove e2e4"))
        assertNull(UciParser.parseInfo("info depth 1 score cp 5")) // no pv
    }

    @Test fun parsesBestMove() {
        assertEquals(UciBestMove("e2e4", "e7e5"), UciParser.parseBestMove("bestmove e2e4 ponder e7e5"))
        assertEquals(UciBestMove("e2e4", null), UciParser.parseBestMove("bestmove e2e4"))
        assertEquals(UciBestMove(null, null), UciParser.parseBestMove("bestmove (none)"))
        assertNull(UciParser.parseBestMove("info depth 1"))
    }

    @Test fun parsesIdAndOptions() {
        assertEquals("Stockfish 17.1", UciParser.parseIdName("id name Stockfish 17.1"))
        assertNull(UciParser.parseIdName("id author the Stockfish developers"))
        val h = UciParser.parseOption("option name Hash type spin default 16 min 1 max 33554432")!!
        assertEquals("Hash", h.name); assertEquals("spin", h.type); assertEquals("16", h.default)
        assertEquals(1L, h.min); assertEquals(33554432L, h.max)
        val w = UciParser.parseOption("option name UCI_ShowWDL type check default false")!!
        assertEquals("UCI_ShowWDL", w.name); assertEquals("check", w.type)
        val n = UciParser.parseOption("option name Debug Log File type string default <empty>")!!
        assertEquals("Debug Log File", n.name)
        assertNull(UciParser.parseOption("uciok"))
    }

    @Test fun collectorConvertsSideToMovePerspectiveToWhite() {
        val white = MultiPvCollector(Color.WHITE)
        white.accept(UciParser.parseInfo(line1)!!)
        white.accept(UciParser.parseInfo(line2)!!)
        val w = white.candidates()
        assertEquals(listOf(1, 2), w.map { it.rank })
        assertEquals(33, w[0].whiteScore.value)
        assertEquals(Wdl(120, 840, 40), w[0].whiteWdl)
        assertEquals("e2e4", w[0].uci)

        val black = MultiPvCollector(Color.BLACK)
        black.accept(UciParser.parseInfo(line1)!!)
        val b = black.candidates()[0]
        assertEquals(-33, b.whiteScore.value) // Black thinks +33 => White perspective -33
        assertEquals(Wdl(40, 840, 120), b.whiteWdl)
        val bm = MultiPvCollector(Color.BLACK)
        bm.accept(UciParser.parseInfo("info depth 9 multipv 1 score mate 2 nodes 1 time 1 pv a1a2")!!)
        assertEquals(Score(ScoreKind.MATE, -2), bm.candidates()[0].whiteScore)
    }

    @Test fun collectorKeepsLatestExactLinePerMultiPvAndPrefersExactOverBound() {
        val c = MultiPvCollector(Color.WHITE)
        c.accept(UciParser.parseInfo("info depth 10 multipv 1 score cp 10 nodes 100 time 5 pv e2e4")!!)
        c.accept(UciParser.parseInfo("info depth 11 multipv 1 score cp 99 lowerbound nodes 200 time 9 pv d2d4")!!)
        c.accept(UciParser.parseInfo("info depth 11 multipv 1 score cp 20 nodes 300 time 11 pv e2e4 e7e5")!!)
        c.accept(UciParser.parseInfo("info depth 11 multipv 2 score cp 99 lowerbound nodes 300 time 11 pv g1f3")!!)
        val r = c.candidates()
        assertEquals(2, r.size)
        assertEquals(20, r[0].whiteScore.value)
        assertEquals(11, r[0].depth)
        assertEquals(99, r[1].whiteScore.value) // only a bound is available for line 2
        assertEquals(11, c.maxDepth)
        assertEquals(300L, c.lastNodes)
        assertTrue(c.lastTimeMs >= 11)
    }
}
