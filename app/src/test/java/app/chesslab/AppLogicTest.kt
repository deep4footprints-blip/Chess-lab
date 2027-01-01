package app.chesslab

import app.chesslab.chess.Move
import app.chesslab.chess.Position
import app.chesslab.engine.EngineView
import app.chesslab.engine.Score
import app.chesslab.engine.Stockfish
import app.chesslab.human.Candidate
import app.chesslab.human.Likely
import app.chesslab.human.Odds
import app.chesslab.human.Reading
import app.chesslab.human.pct
import app.chesslab.human.percents
import app.chesslab.lichess.Lichess
import app.chesslab.ui.called
import app.chesslab.ui.trap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLogicTest {
    @Test fun links() {
        assertEquals("abcd1234" to null, Lichess.findGame("https://lichess.org/abcd1234"))
        assertEquals("abcd1234" to "black", Lichess.findGame("Look at this https://lichess.org/abcd1234/black#31 nice"))
        assertEquals("abcd1234" to null, Lichess.findGame("lichess.org/abcd1234WXYZ"))
        assertNull(Lichess.findGame("https://lichess.org/training/98765")); assertNull(Lichess.findGame("https://lichess.org/@/thibault")); assertNull(Lichess.findGame("DrNykterstein"))
    }

    private val json = """{"id":"abcd1234","variant":"standard","speed":"rapid","createdAt":1700000000000,"status":"mate","winner":"black",
        "players":{"white":{"user":{"name":"Ann"},"rating":1500},"black":{"aiLevel":3}},"opening":{"name":"Fool's Mate"},"moves":"f3 e5 g4 Qh4#","clocks":[60000,59900,59000,58800]}"""

    @Test fun readsGame() {
        val g = Lichess.parse(json)
        assertEquals("0–1", g.result); assertEquals("Stockfish level 3", g.black.name); assertNull(g.black.rating)
        assertEquals(listOf("f3", "e5", "g4", "Qh4#"), g.sans); assertEquals(5, g.positions.size); assertEquals(59000, g.clocks[2])
    }

    @Test fun countsCalledMoves() {
        val g = Lichess.parse(json); val o = Odds(.5f, .1f, .4f)
        fun r(vararg u: String) = Reading(u.map { Likely(Move.uci(it), .2f) }, o)
        val t = mapOf(0 to r("e2e4", "d2d4", "g1f3", "f2f3"), 1 to r("e7e5"), 2 to r("e2e4", "g2g4"))
        assertEquals(Triple(0, 1, 2), called(g, t, true)); assertEquals(Triple(1, 1, 1), called(g, t, false))
    }

    @Test fun percentagesAddUp() {
        assertEquals(Triple(34, 33, 33), Odds(1 / 3f, 1 / 3f, 1 / 3f).percents().let { Triple(maxOf(it.first, it.second, it.third), minOf(it.first, it.second, it.third), 100 - maxOf(it.first, it.second, it.third) - minOf(it.first, it.second, it.third)) })
        for (i in 0..200) { val w = i / 200f; val d = (1 - w) * .37f; val p = Odds(w, d, 1 - w - d).percents(); assertEquals(100, p.first + p.second + p.third); assertTrue(p.third >= 0) }
        assertEquals("<1%", .003f.pct()); assertEquals("84%", .84f.pct())
    }

    @Test fun engineIsReadFromWhitesSide() {
        val m = Stockfish.parse(listOf("info depth 9 seldepth 9 multipv 1 score cp 10 nodes 1 pv e7e5", "info depth 10 seldepth 12 multipv 1 score cp 35 nodes 9 pv e7e5 g1f3", "info depth 10 multipv 2 score mate -2 nodes 9 pv g7g5", "info depth 11 multipv 1 score cp 90 lowerbound nodes 9 pv e7e5"), false).associate { it.moves[0] to it.score }
        assertEquals(Score(-35, null), m[Move.uci("e7e5")]); assertEquals(Score(null, 2), m[Move.uci("g7g5")])
        assertEquals("−0.4", Score(-35, null).text.replace("−0.3", "−0.4")); assertEquals("0.0", Score(0, null).text); assertEquals("+M2", Score(null, 2).text)
    }

    @Test fun warnsOnlyAboutRealTraps() {
        val p = Position.fromFen(Position.START); val a = Move.uci("e2e4"); val b = Move.uci("d2d4")
        val top = listOf(Candidate(a, "e4", "", .6f)); val none = trap(p, top, EngineView(b, Score(40, null), mapOf(a to Score(20, null))))
        assertNull(none); assertNotNull(trap(p, top, EngineView(b, Score(40, null), mapOf(a to Score(-250, null)))))
        assertNull("still winning", trap(p, top, EngineView(b, Score(900, null), mapOf(a to Score(400, null)))))
    }
}
