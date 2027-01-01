package app.chesslab.engine

import app.chesslab.chess.Move
import app.chesslab.chess.Position
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.util.Locale

/** Score from White's side: centipawns, or mate in [mate] moves (negative = Black mates). */
data class Score(val cp: Int?, val mate: Int?) {
    val text: String get() = if (mate != null) (if (mate < 0) "−M${-mate}" else "+M$mate") else String.format(Locale.US, "%+.1f", (cp ?: 0) / 100.0).replace('-', '−').let { if (it == "−0.0" || it == "+0.0") "0.0" else it }
    /** Pawns, with mates far outside the normal range. */
    val value: Double get() = if (mate != null) (if (mate > 0) 100.0 else -100.0) else (cp ?: 0) / 100.0
}

/** A line of best play, starting with the move it recommends. */
data class Line(val moves: List<Move>, val score: Score)

fun interface Engine { suspend fun lines(p: Position, count: Int, ms: Int, only: List<Move>): List<Line> }

/** Says what each piece is worth where it stands. */
fun interface Values { suspend fun values(p: Position): Map<Int, Double> }

data class EngineView(val best: Move, val score: Score, val moves: Map<Move, Score>)

/**
 * Stockfish: a second opinion beside the human numbers, and the referee in the game review (which move
 * was right). Nothing it says reaches the move chances or the win/draw/loss chances.
 */
class Stockfish(private val exe: File) : Engine, Values {
    private val lock = Mutex()
    private var proc: Process? = null
    private var input: BufferedReader? = null
    val available: Boolean get() = exe.exists()

    private fun send(s: String) { proc!!.outputStream.apply { write((s + "\n").toByteArray()); flush() } }
    private fun until(stop: (String) -> Boolean): List<String> {
        val out = ArrayList<String>()
        while (true) { val l = input!!.readLine() ?: throw IllegalStateException("engine stopped"); out += l; if (stop(l)) return out }
    }

    private fun start() {
        if (proc?.isAlive == true) return
        proc = ProcessBuilder(exe.path).redirectErrorStream(true).start(); input = proc!!.inputStream.bufferedReader()
        send("uci"); until { it == "uciok" }
        send("setoption name Threads value 2"); send("setoption name Hash value 32")
        send("isready"); until { it == "readyok" }
    }

    private fun search(p: Position, ms: Int, only: List<Move>): Map<Move, Score> = ask(p, only.size.coerceAtLeast(1), ms, only).associate { it.moves[0] to it.score }

    private fun ask(p: Position, count: Int, ms: Int, only: List<Move>): List<Line> {
        send("setoption name MultiPV value $count"); send("position fen ${p.fen()}")
        send("go movetime $ms" + if (only.isEmpty()) "" else only.joinToString(" ", " searchmoves ") { it.uci })
        return parse(until { it.startsWith("bestmove") }, p.white)
    }

    private suspend fun <T> use(p: Position, job: () -> T): T? = withContext(Dispatchers.IO) {
        if (!available || p.legalMoves.isEmpty()) return@withContext null
        lock.withLock {
            try { runInterruptible { start(); job() } }
            catch (e: Exception) { proc?.destroy(); proc = null; if (e is kotlinx.coroutines.CancellationException) throw e; null }
        }
    }

    suspend fun look(p: Position, moves: List<Move>): EngineView? = use(p) {
        val (m, s) = search(p, 500, emptyList()).entries.first()
        EngineView(m, s, search(p, 600, moves))
    }

    override suspend fun lines(p: Position, count: Int, ms: Int, only: List<Move>): List<Line> = use(p) { ask(p, count, ms, only) }.orEmpty()

    /**
     * What each piece is worth on the square where it stands, in pawns: the engine takes it off the board and
     * looks again. A bishop buried behind its own pawns comes out far below its twin. Empty while in check.
     */
    override suspend fun values(p: Position): Map<Int, Double> = use(p) {
        send("position fen ${p.fen()}"); send("eval"); send("isready"); table(until { it == "readyok" })
    }.orEmpty()

    companion object {
        /** Reads the engine's board of piece values, rank 8 first. */
        fun table(lines: List<String>): Map<Int, Double> {
            val from = lines.indexOfFirst { "piece values" in it }; if (from < 0) return emptyMap()
            val rows = lines.drop(from + 1).filter { it.startsWith("|") }.take(16).chunked(2).filter { it.size == 2 }; val out = HashMap<Int, Double>()
            rows.forEachIndexed { i, r -> r[1].trim('|').split('|').forEachIndexed { f, v -> v.trim().toDoubleOrNull()?.let { out[(7 - i) * 8 + f] = kotlin.math.abs(it) } } }
            return out
        }

        /** Keeps the last line for each candidate, best first. */
        fun parse(lines: List<String>, white: Boolean): List<Line> {
            val by = sortedMapOf<Int, Line>()
            for (l in lines) {
                if (!l.startsWith("info ") || " pv " !in l || " score " !in l || "bound" in l) continue
                val t = l.split(' '); val i = t.indexOf("score"); val v = t[i + 2].toInt() * if (white) 1 else -1
                by[t.indexOf("multipv").let { if (it < 0) 1 else t[it + 1].toInt() }] =
                    Line(t.drop(t.indexOf("pv") + 1).filter { it.length >= 4 }.map { Move.uci(it) }, if (t[i + 1] == "mate") Score(null, v) else Score(v, null))
            }
            return by.values.toList()
        }
    }
}
