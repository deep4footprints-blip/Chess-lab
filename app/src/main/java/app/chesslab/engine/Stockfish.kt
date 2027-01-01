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

data class EngineView(val best: Move, val score: Score, val moves: Map<Move, Score>)

/**
 * Stockfish, used only as a second opinion shown beside the human numbers. Nothing it says reaches
 * the move chances or the win/draw/loss chances.
 */
class Stockfish(private val exe: File) {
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

    private fun search(p: Position, ms: Int, only: List<Move>): Map<Move, Score> {
        send("setoption name MultiPV value ${only.size.coerceAtLeast(1)}"); send("position fen ${p.fen()}")
        send("go movetime $ms" + if (only.isEmpty()) "" else only.joinToString(" ", " searchmoves ") { it.uci })
        return parse(until { it.startsWith("bestmove") }, p.white)
    }

    suspend fun look(p: Position, moves: List<Move>): EngineView? = withContext(Dispatchers.IO) {
        if (!available || p.legalMoves.isEmpty()) return@withContext null
        lock.withLock {
            try {
                runInterruptible {
                    start()
                    val (m, s) = search(p, 500, emptyList()).entries.first()
                    EngineView(m, s, search(p, 600, moves))
                }
            } catch (e: Exception) { proc?.destroy(); proc = null; if (e is kotlinx.coroutines.CancellationException) throw e; null }
        }
    }

    companion object {
        /** Keeps the last line for each candidate, best first. */
        fun parse(lines: List<String>, white: Boolean): Map<Move, Score> {
            val by = sortedMapOf<Int, Pair<Move, Score>>()
            for (l in lines) {
                if (!l.startsWith("info ") || " pv " !in l || " score " !in l || "bound" in l) continue
                val t = l.split(' '); val i = t.indexOf("score"); val v = t[i + 2].toInt() * if (white) 1 else -1
                by[t.indexOf("multipv").let { if (it < 0) 1 else t[it + 1].toInt() }] = Move.uci(t[t.indexOf("pv") + 1]) to if (t[i + 1] == "mate") Score(null, v) else Score(v, null)
            }
            return by.values.toMap(LinkedHashMap())
        }
    }
}
