package app.chesslab

import app.chesslab.chess.Move
import app.chesslab.chess.Position
import app.chesslab.engine.Line
import app.chesslab.engine.Score
import app.chesslab.engine.Stockfish
import app.chesslab.human.Ask
import app.chesslab.human.HumanNet
import app.chesslab.human.Who
import app.chesslab.lichess.Lichess
import app.chesslab.review.Kind
import app.chesslab.review.Reviewer
import app.chesslab.review.Story
import app.chesslab.review.Turn
import app.chesslab.review.Why
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

class ReviewTest {
    private fun line(p: Position, sans: String, cp: Int? = 0, mate: Int? = null): Line {
        var q = p; return Line(sans.split(' ').map { s -> q.parseSan(s)!!.also { q = q.play(it) } }, Score(if (mate == null) cp else null, mate))
    }

    @Test fun countsMaterialOnlyWhenItSettles() {
        val p = Position.fromFen("4k3/8/2p5/3p4/8/2N5/3R4/4K3 w - - 0 1")
        assertEquals("cut off in the middle of an exchange, so nothing is decided yet", 0, Why.haul(p, line(p, "Nxd5 cxd5 Rxd5").moves.take(2), true).net)
        val t = Why.haul(p, line(p, "Nxd5 cxd5 Rxd5 Ke7 Ke2").moves, true); assertEquals(-1, t.net); assertEquals(listOf(2), t.lost)
        assertEquals("the exchange (a rook for a knight)", Why.goods(listOf(4), listOf(2))); assertEquals("a queen and two pawns", Why.goods(listOf(5, 1, 1), emptyList()))
    }

    @Test fun saysWhyAGuardedPieceCouldBeTaken() {
        val p = Position.fromFen("4k3/8/2p5/3p4/8/2N5/3R4/4K3 w - - 0 1")
        val r = Why.reasons(p, line(p, "Nxd5 Kf7 Nf4", 300), null, false, null, null).first { it.kind == Kind.WIN }
        assertTrue(r.text, r.text.endsWith("1.Nxd5. Taking back is not Black’s best: the engine prefers 1…Kf7."))
    }

    @Test fun namesAFork() {
        val p = Position.fromFen("r3k3/8/8/3N4/8/8/8/4K3 w - - 0 1"); val b = line(p, "Nc7+ Kd7 Nxa8 Kc8 Ke2", 300)
        val r = Why.reasons(p, b, null, false, null, null).first()
        assertEquals(Kind.WIN, r.kind); assertTrue(r.text, "wins a rook" in r.text && "fork" in r.text && "king on e8" in r.text)
        val o = Why.options(p, b, listOf(r), null, 3); assertEquals(3, o.toSet().size); assertTrue(Kind.WIN in o && Kind.STOP !in o.filter { Why.danger(p, null) != null })
    }

    @Test fun mateAndMissedMate() {
        val p = Position.fromFen("6k1/5ppp/8/8/8/8/5PPP/R5K1 w - - 0 1"); val b = line(p, "Ra8#", mate = 1); val bad = line(p, "h3 h6", 500)
        assertEquals("Ra8# forces checkmate at once: 1.Ra8#.", Why.reasons(p, b, null, false, null, bad).first().text)
        assertEquals("h3 misses a forced checkmate.", Why.fault(p, bad, b, null, false)); assertTrue("Ra8#" in Why.fault(p, bad, b, null, true))
    }

    @Test fun seesAThreat() {
        val p = Position.fromFen("6k1/5ppp/8/8/8/8/r4PPP/1R4K1 b - - 0 1")
        assertEquals("White was threatening Rb8#.", Why.danger(p, line(p.pass()!!, "Rb8#", mate = 1)))
        assertNull(Why.danger(p, line(p.pass()!!, "h3 h6", 0)))
    }

    /** A perfect game keeps 100%, and a queen thrown away costs the side that did it. */
    @Test fun accuracyBlamesTheRightSide() {
        val g = Lichess.parse(JSONArray(javaClass.getResource("/games.json")!!.readText()).getJSONObject(1).toString())
        val even = List(g.positions.size) { Score(15, null) }; assertEquals(100 to 100, Reviewer.accuracy(g, even))
        val drop = even.mapIndexed { i, s -> if (i >= 20) Score(-900, null) else s }; val (w, b) = Reviewer.accuracy(g, drop)
        // position 20 arises after Black's tenth move, so a fall for White there is Black's gain and nobody's slip
        assertEquals(100, w); assertEquals(100, b)
        val (x, y) = Reviewer.accuracy(g, even.mapIndexed { i, s -> if (i >= 21) Score(-900, null) else s }); assertTrue("$x", x!! < 95); assertEquals(100, y)
    }

    /** The whole review on real games with a real engine. Prints everything so the explanations can be read. */
    @Test fun reviewsRealGames() = runBlocking {
        val sf = Stockfish(File(System.getenv("STOCKFISH") ?: "/usr/games/stockfish")); assumeTrue(sf.available)
        val net = HumanNet(Who.MASTERS, RandomAccessFile(File("src/main/assets/models/masters.onnx"), "r").channel.let { it.map(FileChannel.MapMode.READ_ONLY, 0, it.size()) }, 4)
        val a = JSONArray(javaClass.getResource("/games.json")!!.readText()); var all = 0; var asked = 0
        for (i in 0 until a.length()) {
            val g = Lichess.parse(a.getJSONObject(i).toString()); val r = Reviewer(sf).review(g) {}!!
            val gm = (16..24 step 2).filter { it < g.positions.size }.associateWith { net.read(listOf(Ask(g.positions.take(it + 1), 2578, 2578))).first().odds }
            println("\n=== GAME $i ${g.white.rating} v ${g.black.rating} ${g.result} ${g.how}  acc ${r.white.accuracy}/${r.black.accuracy}  W ${r.white.inaccuracies}/${r.white.mistakes}/${r.white.blunders}  B ${r.black.inaccuracies}/${r.black.mistakes}/${r.black.blunders}")
            Story.tell(g, r, gm).forEach { println("  | $it") }
            assertEquals(r, Reviewer.load(g, Reviewer.save(r)))
            assertTrue(r.moments.size <= Reviewer.MOST)
            for (k in r.moments) {
                val p = g.positions[k.ply]; val prev = g.moves.getOrNull(k.ply - 1); val took = prev != null && g.positions[k.ply - 1].isCapture(prev)
                val why = Why.reasons(p, k.best, prev, took, k.threat, k.played.takeIf { k.turn != Turn.FOUND }, k.cost); val o = Why.options(p, k.best, why, k.threat, k.ply); all++; if (o.isNotEmpty()) asked++
                println("  ${k.turn} ${Why.line(p, listOf(g.moves[k.ply]))} (${k.played.score.text}) best ${p.san(k.best.moves[0])} (${k.best.score.text}) cost ${k.cost.toInt()}   ${p.fen()}")
                why.forEach { println("      ${it.kind}: ${it.text}") }
                println("      fault: " + Why.fault(p, k.played, k.best, k.threat, true)); println("      ask: " + o.joinToString(" / ") { it.claim })
                if (o.isNotEmpty()) { assertEquals(1, o.count { it == why[0].kind }); assertEquals(3, o.toSet().size) }
                assertNotNull(k.best.moves.firstOrNull())
            }
        }
        println("asked why at $asked of $all moments"); net.close()
    }

    @Test fun picksTheRightSound() {
        fun s(fen: String, u: String) = Sound.of(Position.fromFen(fen), Move.uci(u))
        assertEquals(Sound.MOVE, s(Position.START, "e2e4")); assertEquals(Sound.CAPTURE, s("4k3/8/8/3p4/4P3/8/8/4K3 w - - 0 1", "e4d5"))
        assertEquals(Sound.CASTLE, s("4k3/8/8/8/8/8/8/4K2R w K - 0 1", "e1g1")); assertEquals(Sound.CHECK, s("4k3/8/8/8/8/8/8/4K2R w K - 0 1", "h1h8"))
        assertEquals(Sound.PROMOTE, s("8/1P2k3/8/8/8/8/8/4K3 w - - 0 1", "b7b8n")); assertEquals(Sound.END, s("6k1/5ppp/8/8/8/8/8/R3K3 w - - 0 1", "a1a8"))
    }
}
