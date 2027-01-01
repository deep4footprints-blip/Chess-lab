package app.chesslab.human

import android.content.Context
import app.chesslab.chess.End
import app.chesslab.chess.Move
import app.chesslab.chess.Position
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap

/** One of the three moves a human is most likely to play. */
data class Candidate(
    val move: Move, val san: String, val text: String, val p: Float,
    /** Win/draw/loss chances once this move is on the board. */
    val after: Odds? = null,
    /** How humans would most likely carry on, in SAN. */
    val then: List<String> = emptyList(),
)

data class View(val reading: Reading, val top: List<Candidate>, val complete: Boolean)

/** A game position plus everything that led to it, and who is playing. */
data class Node(val line: List<Position>, val path: String, val whiteElo: Int, val blackElo: Int)

/** Runs the networks. Win chances come from the same network that predicts the moves, never from an engine. */
class Analyst(private val context: Context) {
    private val lock = Mutex()
    private var net: HumanNet? = null
    private val readings = ConcurrentHashMap<String, Reading>()
    private val views = ConcurrentHashMap<String, View>()

    private fun key(who: Who, n: Node) = "$who|${n.whiteElo}|${n.blackElo}|${n.path}"

    private fun open(who: Who): HumanNet {
        net?.let { if (it.who == who) return it; it.close(); net = null }
        val buf = context.assets.openFd("models/${who.asset}").use { fd ->
            fd.createInputStream().channel.use { it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength) }
        }
        return HumanNet(who, buf, Runtime.getRuntime().availableProcessors().coerceIn(1, 4)).also { net = it }
    }

    private fun ask(who: Who, n: Node) = if (who == Who.MASTERS) Ask(n.line, GM, GM) else Ask(n.line, n.whiteElo, n.blackElo)

    suspend fun read(who: Who, nodes: List<Node>): List<Reading> = withContext(Dispatchers.Default) {
        val missing = nodes.filter { !readings.containsKey(key(who, it)) }
        if (missing.isNotEmpty()) lock.withLock {
            val n = open(who); val t = System.nanoTime()
            n.read(missing.map { ask(who, it) }).also { android.util.Log.i("chesslab", "$who: ${missing.size} positions in ${(System.nanoTime() - t) / 1_000_000} ms") }
        }
            .forEachIndexed { i, r -> readings[key(who, missing[i])] = r }
        nodes.map { readings.getValue(key(who, it)) }
    }

    fun cached(who: Who, n: Node): Reading? = readings[key(who, n)]

    /** Move chances and win chances first, then what each of the three moves leads to. */
    fun view(who: Who, n: Node, depth: Int = 4): Flow<View> = flow {
        views[key(who, n)]?.let { emit(it); return@flow }
        val pos = n.line.last(); val r = read(who, listOf(n)).first()
        var top = r.moves.take(3).map { Candidate(it.move, pos.san(it.move), pos.describe(it.move), it.p) }
        emit(View(r, top, false))
        val ends = top.map { n.then(it.move) }.toMutableList()
        for (step in 0 until depth) {
            val open = ends.indices.filter { ends[it].line.last().end == End.NONE }
            val rs = if (open.isEmpty()) emptyList() else read(who, open.map { ends[it] })
            top = top.mapIndexed { i, c ->
                val at = open.indexOf(i); val last = ends[i].line.last()
                if (at < 0) return@mapIndexed if (step == 0) c.copy(after = finished(last)) else c
                val m = rs[at].moves.first().move
                ends[i] = ends[i].then(m)
                c.copy(after = if (step == 0) rs[at].odds else c.after, then = c.then + last.san(m))
            }
            emit(View(r, top, false))
            if (open.isEmpty()) break
        }
        views[key(who, n)] = View(r, top, true); emit(View(r, top, true))
    }.flowOn(Dispatchers.Default)

    companion object {
        /** The level the masters network was tuned at. */
        const val GM = 2578
        fun finished(p: Position): Odds? = when (p.end) {
            End.CHECKMATE -> if (p.white) Odds(0f, 0f, 1f) else Odds(1f, 0f, 0f)
            End.STALEMATE -> Odds(0f, 1f, 0f)
            End.NONE -> null
        }
    }
}

fun Node.then(m: Move) = copy(line = line + line.last().play(m), path = "$path ${m.uci}")

/** Whole percentages that always add up to 100. */
fun Odds.percents(): Triple<Int, Int, Int> {
    val v = floatArrayOf(white * 100, draw * 100, black * 100); val i = IntArray(3) { v[it].toInt() }
    val order = (0..2).sortedByDescending { v[it] - i[it] }
    for (k in 0 until (100 - i.sum()).coerceIn(0, 3)) i[order[k]]++
    return Triple(i[0], i[1], i[2])
}

/** "84%", or "<1%" for the long tail. */
fun Float.pct(): String = if (this < 0.005f) "<1%" else "${Math.round(this * 100)}%"
