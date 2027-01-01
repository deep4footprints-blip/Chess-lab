package app.chesslab

import app.chesslab.chess.Position
import app.chesslab.chess.sqName
import app.chesslab.chess.sqOf
import app.chesslab.engine.Stockfish
import app.chesslab.human.Ask
import app.chesslab.human.HumanNet
import app.chesslab.human.Who
import app.chesslab.insight.Anatomy
import app.chesslab.insight.Insight
import app.chesslab.insight.Masters
import app.chesslab.insight.Reader
import app.chesslab.insight.Structures
import app.chesslab.insight.Studies
import app.chesslab.lichess.Lichess
import app.chesslab.review.Reviewer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import app.chesslab.insight.Ask as Question

class InsightTest {
    private val carlsbad = "r1bqrnk1/pp2bppp/2p2n2/3p2B1/3P4/2NBPN2/PPQ2PPP/R4RK1 w - - 2 11"
    private val isolani = "r1bq1rk1/p3bppp/1pn1pn2/8/3P4/P1NB1N2/1P3PPP/R1BQR1K1 w - - 0 12"
    private val french = "r1b1k2r/pp2bppp/1qn1p3/3pPn2/1P1P4/P4N2/1B3PPP/RN1QKB1R w KQkq - 3 10"
    private val knight = "r2q1rk1/1p2bppp/p2p4/3Np3/4P3/8/PPPQ1PPP/3R1RK1 w - - 0 16"
    private fun a(fen: String) = Anatomy(Position.fromFen(fen))

    @Test fun knowsTheStructures() {
        for ((fen, name) in listOf(
            carlsbad to "Carlsbad", isolani to "Isolated queen’s pawn", french to "Advance chain, d4–e5",
            "r1bq1rk1/ppp1n1bp/3p1np1/3Pp3/2P1Pp2/2NN1P2/PP1BB1PP/R2Q1RK1 w - - 0 13" to "King’s Indian chain",
            "r2q1rk1/1p1nbppp/p2pbn2/4p3/4P3/1NN1BP2/PPPQ2PP/2KR1B1R w - - 5 11" to "Sicilian with e5: the hole on d5",
            "r4rk1/pp2ppbp/3pbnp1/q7/2P1P3/2N1B3/PP1QBPPP/R4RK1 w - - 7 12" to "Maróczy bind",
            "r1bqr1k1/pp1n1pbp/3p1np1/2pP4/4P3/2N5/PP1NBPPP/R1BQ1RK1 w - - 8 11" to "Benoni",
            "r1b2rk1/pp1nq1pp/2pbpn2/3pNp2/2PP4/1P4P1/PB2PPBP/RN1Q1RK1 w - - 5 10" to "Stonewall",
            "r1bq1rk1/bpp2pp1/p1np1n1p/4p3/4P3/1BPP1N1P/PP3PP1/RNBQR1K1 w - - 0 10" to "Slow centre, pawns on d3 and d6",
            "2rq1rk1/pb2bppp/1p2pn2/8/2PP4/3B1N2/PB2QPPP/2R2RK1 w - - 0 15" to "Hanging pawns",
        )) assertEquals(fen, name, Structures.of(a(fen))?.name)
    }

    @Test fun seesWhatIsWeak() {
        assertTrue(a(isolani).weaknesses(true).first().sq == sqOf("d4")); assertTrue(a(knight).weaknesses(false).map { sqName(it.sq) }.containsAll(listOf("d5", "d6")))
        assertTrue("the French bishop", a(french).badBishop(sqOf("c8"))); assertFalse("outside the chain", a(carlsbad).badBishop(sqOf("g5"))); assertTrue(a(knight).badBishop(sqOf("e7")))
        assertEquals(emptyList<Any>(), a(Position.START).weaknesses(true))
    }

    @Test fun readsTheEnginesTable() {
        val t = Stockfish.table(listOf(" NNUE derived piece values:", "+---+", "|   r   |       |   b   |       |       |       |   k   |       |", "| -4.28 |       | -3.04 |       |       |       |       |       |", "+---+"))
        assertEquals(mapOf(56 to 4.28, 58 to 3.04), t)
    }

    private fun check(x: Insight, p: Position) {
        for (w in listOf(true, false)) for (q in x.plans.getValue(w)) { assertFalse(q.name + q.why + q.how + q.proof, Regex("[{}$]|null").containsMatchIn(q.name + q.why + q.how + q.proof)); var b = p; for (m in q.line) { assertTrue(m in b.legalMoves); b = b.play(m) } }
        for (q in Studies.asks(x, p.white)) if (q == Question.PLAN || q == Question.DEFENCE) { val o = Studies.options(x, q, p.white, 7); assertEquals(3, o.toSet().size); assertEquals(1, o.count { Studies.judge(x, q, p.white, choice = it).right }) }
        assertTrue(Studies.judge(x, Question.VERDICT, p.white, level = x.level).right)
        assertTrue(Studies.judge(x, Question.WEAK, p.white, marks = Studies.targets(x).map { it.sq }.toSet()).right)
    }

    /** The whole reading with the real engine and the real network, on textbook positions and on real games. */
    @Test fun explainsPositions() = runBlocking {
        val sf = Stockfish(File(System.getenv("STOCKFISH") ?: "/usr/games/stockfish")); assumeTrue(sf.available)
        val net = HumanNet(Who.MASTERS, RandomAccessFile(File("src/main/assets/models/masters.onnx"), "r").channel.let { it.map(FileChannel.MapMode.READ_ONLY, 0, it.size()) }, 4)
        val r = Reader(sf, sf, Masters { l -> net.read(l.map { Ask(it, 2578, 2578) }) }, 600)
        suspend fun show(name: String, h: List<Position>): Insight {
            val x = r.read(h)!!; val p = h.last(); check(x, p); println("\n=== READ $name  ${p.fen()}\n  ${x.headline} | ${x.structure.title}"); x.tactic?.let { println("  ! $it") }; x.verdict.forEach { println("  | $it") }
            for (w in listOf(true, false)) { println("  weak: " + x.weak.getValue(w).joinToString { sqName(it.sq) + " " + it.flaw } + "  worst: ${x.worst[w]?.text}"); x.plans.getValue(w).forEach { println("  ${if (w) "W" else "B"} ${if (it.attack) "attack" else "defend"}: ${it.name}  [${it.proof}] ${it.timing ?: ""}") } }
            println("  " + x.now); return x
        }
        val k = show("good knight", listOf(Position.fromFen(knight))); assertEquals(2, k.level); assertEquals("e7", sqName(k.worst.getValue(false).sq))
        val f = show("French", listOf(Position.fromFen(french))); assertEquals("c8", sqName(f.worst.getValue(false).sq)); assertEquals("b1", sqName(f.worst.getValue(true).sq))
        val i = show("isolani", listOf(Position.fromFen(isolani))); assertTrue(i.plans.getValue(true).any { it.key.startsWith("iqp") && it.proven }); assertTrue(i.plans.getValue(false).any { it.key in setOf("iqp-block", "iqp-press", "outpost") && it.proven })
        val a = JSONArray(javaClass.getResource("/games.json")!!.readText())
        for (n in 0 until 5) {
            val g = Lichess.parse(a.getJSONObject(n).toString()); val rv = Reviewer(sf, 60, 60).review(g) {}!!; val st = Studies.stops(g, rv.scores, sf, 60)
            assertTrue("$st", st.size in 0..Studies.MOST && st.zipWithNext().all { (x, y) -> y - x >= 9 })
            for (s in st) assertEquals("quiet", false, show("game $n after ${g.sans[s - 1]} (${g.positions[s].fullmove})", g.positions.take(s + 1)).tactic.orEmpty().startsWith("Settle"))
        }
        net.close()
    }
}
