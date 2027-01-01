package app.chesslab.human

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import app.chesslab.chess.Move
import app.chesslab.chess.Position
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

/** Chances that White wins, that it is drawn, and that Black wins. Sums to 1. */
data class Odds(val white: Float, val draw: Float, val black: Float) {
    fun win(whiteSide: Boolean) = if (whiteSide) white else black
    fun score(whiteSide: Boolean) = win(whiteSide) + draw / 2
}

data class Likely(val move: Move, val p: Float)

/** What a human would do here ([moves], most likely first) and how such games end ([odds]). */
data class Reading(val moves: List<Likely>, val odds: Odds)

/** A position with the positions before it (oldest first, current last) and the ratings of the players. */
class Ask(val line: List<Position>, val whiteElo: Int, val blackElo: Int)

enum class Who(val asset: String) {
    /** Maia-3 79M: trained on Lichess games of every level, told both players' ratings. */
    PLAYERS("players.onnx"),
    /** DSC-79M: same design, tuned on classical games between 2400+ players. */
    MASTERS("masters.onnx"),
}

/**
 * Turns positions into the numbers the networks were trained on. The board is always seen from the
 * side to move: for Black it is flipped top to bottom and the colours are swapped.
 */
object Encoding {
    const val MAIA = 96
    const val DSC = 104

    private fun pieces(p: Position, fromWhite: Boolean, out: FloatArray, offset: Int, stride: Int) {
        for (s in 0..63) {
            val v = p[s]; if (v == 0) continue
            val o = if (fromWhite) s else s xor 56
            val own = (v > 0) == fromWhite
            out[offset + o * stride + abs(v) - 1 + if (own) 0 else 6] = 1f
        }
    }

    /** 8 boards, oldest first, each seen by whoever was to move in it; short histories repeat the oldest. */
    fun maia(line: List<Position>, out: FloatArray, at: Int) {
        val h = line.takeLast(8)
        for (slot in 0 until 8) { val b = h[(slot - (8 - h.size)).coerceAtLeast(0)]; pieces(b, b.white, out, at + slot * 12, MAIA) }
    }

    /** 8 boards, newest first, all seen by the player to move now, plus castling, en passant, repetition and the 50-move count. */
    fun dsc(line: List<Position>, out: FloatArray, at: Int) {
        val now = line.last(); val w = now.white
        for (slot in 0 until 8) pieces(line[(line.size - 1 - slot).coerceAtLeast((line.size - 8).coerceAtLeast(0))], w, out, at + slot * 12, DSC)
        val c = now.castling
        val own = if (w) c else c shr 2; val opp = if (w) c shr 2 else c
        val seen = line.count { it.key == now.key } - 1
        for (s in 0..63) {
            val i = at + s * DSC
            out[i + 96] = (own and 1).toFloat(); out[i + 97] = (own shr 1 and 1).toFloat()
            out[i + 98] = (opp and 1).toFloat(); out[i + 99] = (opp shr 1 and 1).toFloat()
            out[i + 101] = if (seen >= 1) 1f else 0f; out[i + 102] = if (seen >= 2) 1f else 0f
            out[i + 103] = min(now.halfmove, 100).toFloat()
        }
        if (now.epLegal) out[at + (if (w) now.ep else now.ep xor 56) * DSC + 100] = 1f
    }

    fun index(who: Who, m: Move, white: Boolean): Int {
        val f = if (white) m.from else m.from xor 56; val t = if (white) m.to else m.to xor 56
        return if (who == Who.PLAYERS) {
            if (m.promo == 0) f * 64 + t else 4096 + 32 * (f and 7) + 4 * (t and 7) + (5 - m.promo) // queen, rook, bishop, knight
        } else (f * 64 + t) * 4 + when (m.promo) { 4 -> 1; 3 -> 2; 2 -> 3; else -> 0 }
    }
}

/** One network. Every answer is a single look at the position: no search, no engine evaluation. */
class HumanNet(val who: Who, model: ByteBuffer, threads: Int) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = OrtSession.SessionOptions().use { o ->
        o.setIntraOpNumThreads(threads)
        o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        env.createSession(model, o)
    }

    /** One position at a time: 8-bit maths scales itself to each batch, so mixing positions would nudge the answers. */
    fun read(asks: List<Ask>): List<Reading> = asks.flatMap { run(listOf(it)) }

    private fun run(asks: List<Ask>): List<Reading> {
        val n = asks.size; val dim = if (who == Who.PLAYERS) Encoding.MAIA else Encoding.DSC
        val x = FloatArray(n * 64 * dim); val self = FloatArray(n); val opp = FloatArray(n); val ctx = LongArray(n * 4)
        asks.forEachIndexed { i, a ->
            val w = a.line.last().white
            if (who == Who.PLAYERS) Encoding.maia(a.line, x, i * 64 * dim) else Encoding.dsc(a.line, x, i * 64 * dim)
            self[i] = (if (w) a.whiteElo else a.blackElo).toFloat(); opp[i] = (if (w) a.blackElo else a.whiteElo).toFloat()
            ctx[i * 4] = 4; ctx[i * 4 + 1] = 1; ctx[i * 4 + 2] = 1; ctx[i * 4 + 3] = min(a.line.size - 1, 7).toLong()
        }
        val feed = LinkedHashMap<String, OnnxTensor>()
        try {
            feed["tokens"] = OnnxTensor.createTensor(env, floats(x), longArrayOf(n.toLong(), 64, dim.toLong()))
            feed["elo_self"] = OnnxTensor.createTensor(env, floats(self), longArrayOf(n.toLong()))
            feed["elo_opp"] = OnnxTensor.createTensor(env, floats(opp), longArrayOf(n.toLong()))
            if (who == Who.MASTERS) feed["context"] = OnnxTensor.createTensor(env, LongBuffer.wrap(ctx), longArrayOf(n.toLong(), 4))
            session.run(feed).use { r ->
                val pol = (r[0] as OnnxTensor).floatBuffer; val wdl = (r[1] as OnnxTensor).floatBuffer
                val width = pol.remaining() / n
                return asks.mapIndexed { i, a -> decode(a.line.last(), pol, i * width, wdl, i * 3) }
            }
        } finally { feed.values.forEach { it.close() } }
    }

    private fun decode(pos: Position, pol: FloatBuffer, at: Int, wdl: FloatBuffer, wat: Int): Reading {
        val ms = pos.legalMoves
        val p = softmax(FloatArray(ms.size) { pol.get(at + Encoding.index(who, ms[it], pos.white)) })
        val v = softmax(FloatArray(3) { wdl.get(wat + it) }) // loss, draw, win for the side to move
        return Reading(ms.indices.map { Likely(ms[it], p[it]) }.sortedByDescending { it.p },
            if (pos.white) Odds(v[2], v[1], v[0]) else Odds(v[0], v[1], v[2]))
    }

    override fun close() = session.close()

    companion object {
        private fun floats(a: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); rewind() }

        fun softmax(z: FloatArray): FloatArray {
            if (z.isEmpty()) return z
            val m = z.max(); val e = FloatArray(z.size) { exp(z[it] - m) }; val s = e.sum()
            return FloatArray(z.size) { e[it] / s }
        }
    }
}
