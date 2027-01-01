package app.chesslab

import app.chesslab.chess.Move
import app.chesslab.chess.Position
import app.chesslab.human.Ask
import app.chesslab.human.HumanNet
import app.chesslab.human.Who
import app.chesslab.human.percents
import app.chesslab.human.pct
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import kotlin.math.abs

/** Runs the very files that go into the APK and compares them with the authors' own Python code. */
class NetworkTest {
    private fun net(w: Who) = HumanNet(w, RandomAccessFile(File("src/main/assets/models/${w.asset}"), "r").channel.let { it.map(FileChannel.MapMode.READ_ONLY, 0, it.size()) }, 4)
    private fun line(moves: String, from: String = Position.START): List<Position> = moves.split(' ').filter { it.isNotEmpty() }.runningFold(Position.fromFen(from)) { p, m -> p.play(Move.uci(m)) }

    @Test fun agreesWithTheOriginals() {
        val g = JSONObject(javaClass.getResource("/golden.json")!!.readText())
        for (w in Who.entries) net(w).use { n ->
            val cases = g.getJSONArray(w.name.lowercase())
            for (i in 0 until cases.length()) {
                val c = cases.getJSONObject(i); val l = line(c.getString("moves")); val r = n.read(listOf(Ask(l, c.getInt("white"), c.getInt("black")))).first()
                val odds = if (l.last().white) listOf(r.odds.white, r.odds.draw, r.odds.black) else listOf(r.odds.black, r.odds.draw, r.odds.white)
                println("$w ${c.getString("name")}: " + r.moves.take(3).joinToString { l.last().san(it.move) + " " + it.p.pct() } + "  W/D/B ${r.odds.percents()}")
                println("    original: " + c.getJSONArray("top").let { t -> (0..2).joinToString { l.last().san(Move.uci(t.getJSONArray(it).getString(0))) + " " + t.getJSONArray(it).getDouble(1).toFloat().pct() } } + "  mover W/D/L ${c.getJSONArray("wdl")}")
                for ((top, wdl, tol) in listOf(Triple("phone_top", "phone_wdl", .05), Triple("top", "wdl", .09))) {
                    val t = c.getJSONArray(top)
                    for (k in 0 until t.length()) { val e = t.getJSONArray(k); val got = r.moves.first { it.move.uci == e.getString(0) }.p; assertTrue("$w ${c.getString("name")} ${e.getString(0)}: $got v ${e.getDouble(1)}", abs(got - e.getDouble(1)) < tol) }
                    for (k in 0..2) assertEquals("$w ${c.getString("name")} odds", c.getJSONArray(wdl).getDouble(k), odds[k].toDouble(), tol)
                }
                assertEquals(c.getJSONArray("top").getJSONArray(0).getString(0), r.moves[0].move.uci)
                assertEquals(1.0, r.moves.sumOf { it.p.toDouble() }, 1e-4)
            }
        }
    }

    @Test fun batchesMatchSingles() = net(Who.PLAYERS).use { n ->
        val l = line("e2e4 e7e5 g1f3 b8c6 f1b5 a7a6"); val asks = (1..l.size).map { Ask(l.take(it), 1600, 1700) }
        n.read(asks).zip(asks.map { n.read(listOf(it)).first() }).forEach { (a, b) -> assertEquals(b.odds.white, a.odds.white, 1e-5f); assertEquals(b.moves[0].move, a.moves[0].move) }
    }

    @Test fun ratingsMatter() = net(Who.PLAYERS).use { n ->
        val l = line("e2e4 e7e5 g1f3 b8c6"); val (even, under) = n.read(listOf(Ask(l, 1600, 1600), Ask(l, 1600, 2000)))
        assertTrue(under.odds.white < even.odds.white - .15f)
    }

    /** Not a pass/fail test: prints the same moments FIDE showed on air so the two can be compared. */
    @Test fun besideTheBroadcast() = net(Who.MASTERS).use { n ->
        val g6 = "e2e4 c7c5 g1f3 g7g6 d2d4 c5d4 d1d4 g8f6 e4e5 b8c6 d4a4 f6d5 c1d2 f8g7 b1c3 d5b6 a4f4 e8g8 e1c1 f7f6 e5f6 f8f6 f4g3 d7d5 d2e3 f6f3 g3f3 d5d4 c3e4 c8e6 e3f4 e6d5 a2a3 d8d7 e4c5 d7c8 c5e4 c6a5 f1d3 c8c6 f3e2 a5c4 d1e1 a8c8 e2g4 b6a4 e1e2 a4b2 d3c4 c6c4"
        val l = line(g6)
        for (i in 23 until l.size) { val r = n.read(listOf(Ask(l.take(i + 1), 2710, 2782))).first(); println("G6 after ply $i (move ${l[i].fullmove}): W/D/B ${r.odds.percents()}  next: " + r.moves.take(3).joinToString { l[i].san(it.move) + " " + it.p.pct() }) }
        val e = line("", "8/7k/8/Q3b3/P2q2Pp/1P3P2/6K1/8 w - - 0 63")
        n.read(listOf(Ask(e, 2782, 2710))).first().let { r -> println("G13 move 63: W/D/B ${r.odds.percents()}  next: " + r.moves.take(3).joinToString { e[0].san(it.move) + " " + it.p.pct() } + "   (FIDE showed Qe1 84%, Kh3 12%, Qb5 2%)") }
    }
}
