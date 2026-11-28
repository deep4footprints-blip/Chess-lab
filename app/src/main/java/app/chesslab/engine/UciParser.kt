package app.chesslab.engine

import app.chesslab.domain.Candidate
import app.chesslab.domain.Color
import app.chesslab.domain.Score
import app.chesslab.domain.ScoreKind
import app.chesslab.domain.Wdl

enum class Bound { EXACT, LOWER, UPPER }

/** One parsed `info` line. Score and WDL are from the SIDE TO MOVE's perspective (UCI convention). */
data class UciInfo(
    val depth: Int?,
    val selDepth: Int?,
    val multiPv: Int,
    val score: Score?,
    val bound: Bound,
    val wdl: Wdl?,
    val nodes: Long?,
    val nps: Long?,
    val timeMs: Long?,
    val pv: List<String>,
)

data class UciBestMove(val move: String?, val ponder: String?)

data class UciOption(
    val name: String,
    val type: String,
    val default: String?,
    val min: Long?,
    val max: Long?,
)

object UciParser {

    fun parseInfo(line: String): UciInfo? {
        val t = line.trim().split(Regex("\\s+"))
        if (t.isEmpty() || t[0] != "info") return null
        var depth: Int? = null
        var seldepth: Int? = null
        var multipv = 1
        var score: Score? = null
        var bound = Bound.EXACT
        var wdl: Wdl? = null
        var nodes: Long? = null
        var nps: Long? = null
        var time: Long? = null
        var pv: List<String> = emptyList()
        var i = 1
        while (i < t.size) {
            when (t[i]) {
                "depth" -> { depth = t.getOrNull(i + 1)?.toIntOrNull(); i += 2 }
                "seldepth" -> { seldepth = t.getOrNull(i + 1)?.toIntOrNull(); i += 2 }
                "multipv" -> { multipv = t.getOrNull(i + 1)?.toIntOrNull() ?: 1; i += 2 }
                "nodes" -> { nodes = t.getOrNull(i + 1)?.toLongOrNull(); i += 2 }
                "nps" -> { nps = t.getOrNull(i + 1)?.toLongOrNull(); i += 2 }
                "time" -> { time = t.getOrNull(i + 1)?.toLongOrNull(); i += 2 }
                "hashfull", "tbhits", "currmovenumber", "cpuload", "currmove" -> i += 2
                "score" -> {
                    val kind = t.getOrNull(i + 1)
                    val v = t.getOrNull(i + 2)?.toIntOrNull()
                    if (v != null) {
                        score = when (kind) {
                            "cp" -> Score(ScoreKind.CP, v)
                            "mate" -> Score(ScoreKind.MATE, v)
                            else -> null
                        }
                    }
                    i += 3
                    when (t.getOrNull(i)) {
                        "lowerbound" -> { bound = Bound.LOWER; i++ }
                        "upperbound" -> { bound = Bound.UPPER; i++ }
                    }
                }
                "wdl" -> {
                    val w = t.getOrNull(i + 1)?.toIntOrNull()
                    val d = t.getOrNull(i + 2)?.toIntOrNull()
                    val l = t.getOrNull(i + 3)?.toIntOrNull()
                    if (w != null && d != null && l != null) wdl = Wdl(w, d, l)
                    i += 4
                }
                "pv" -> { pv = t.subList(i + 1, t.size); i = t.size }
                "string", "refutation", "currline" -> i = t.size
                else -> i++
            }
        }
        if (score == null || pv.isEmpty()) return null
        return UciInfo(depth, seldepth, multipv, score, bound, wdl, nodes, nps, time, pv)
    }

    fun parseBestMove(line: String): UciBestMove? {
        val t = line.trim().split(Regex("\\s+"))
        if (t.isEmpty() || t[0] != "bestmove") return null
        val mv = t.getOrNull(1)?.takeIf { it != "(none)" && it != "0000" }
        val ponder = if (t.getOrNull(2) == "ponder") t.getOrNull(3) else null
        return UciBestMove(mv, ponder)
    }

    /** `id name Stockfish 17.1` -> "Stockfish 17.1". */
    fun parseIdName(line: String): String? =
        if (line.startsWith("id name ")) line.removePrefix("id name ").trim() else null

    /** `option name Hash type spin default 16 min 1 max 33554432`. */
    fun parseOption(line: String): UciOption? {
        if (!line.startsWith("option name ")) return null
        val rest = line.removePrefix("option name ")
        val typeIdx = rest.indexOf(" type ")
        if (typeIdx < 0) return null
        val name = rest.substring(0, typeIdx).trim()
        val tail = rest.substring(typeIdx + 6).trim().split(Regex("\\s+"))
        val type = tail.firstOrNull() ?: return null
        fun after(key: String): String? = tail.indexOf(key).takeIf { it >= 0 }?.let { tail.getOrNull(it + 1) }
        return UciOption(name, type, after("default"), after("min")?.toLongOrNull(), after("max")?.toLongOrNull())
    }
}

/**
 * Keeps the latest EXACT info line for each MultiPV index, then converts to White-perspective
 * [Candidate]s (spec §5.1). Bound lines are used only when no exact line exists.
 */
class MultiPvCollector(private val sideToMove: Color) {
    private val exact = HashMap<Int, UciInfo>()
    private val bounded = HashMap<Int, UciInfo>()
    var maxDepth: Int = 0
        private set
    var lastNodes: Long = 0
        private set
    var lastTimeMs: Long = 0
        private set

    fun accept(info: UciInfo) {
        info.depth?.let { if (it > maxDepth) maxDepth = it }
        info.nodes?.let { if (info.multiPv == 1 && it >= lastNodes) lastNodes = it }
        info.timeMs?.let { if (info.multiPv == 1 && it >= lastTimeMs) lastTimeMs = it }
        if (info.bound == Bound.EXACT) exact[info.multiPv] = info else bounded[info.multiPv] = info
    }

    fun candidates(): List<Candidate> {
        val keys = (exact.keys + bounded.keys).sorted()
        return keys.map { k ->
            val info = exact[k] ?: bounded.getValue(k)
            val s = info.score!!
            val sign = sideToMove.sign
            Candidate(
                rank = k,
                uci = info.pv.first(),
                pv = info.pv,
                whiteScore = Score(s.kind, s.value * sign),
                whiteWdl = info.wdl?.let { if (sign == 1) it else it.flip() },
                depth = info.depth ?: 0,
                selDepth = info.selDepth ?: 0,
                nodes = info.nodes ?: 0,
                timeMs = info.timeMs ?: 0,
            )
        }
    }
}
