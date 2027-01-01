package app.chesslab.chess

import kotlin.math.abs

/** Squares are 0 = a1 … 7 = h1 … 63 = h8. Pieces: 1..6 = white P N B R Q K, negative = black. */
const val P = 1; const val N = 2; const val B = 3; const val R = 4; const val Q = 5; const val K = 6

fun sqName(s: Int): String = "${'a' + (s and 7)}${'1' + (s shr 3)}"
fun sqOf(name: String): Int = (name[0] - 'a') + 8 * (name[1] - '1')

data class Move(val from: Int, val to: Int, val promo: Int = 0) {
    val uci: String get() = sqName(from) + sqName(to) + if (promo == 0) "" else " pnbrq"[promo].toString()

    companion object {
        fun uci(s: String) = Move(sqOf(s), sqOf(s.substring(2)), if (s.length > 4) " pnbrq".indexOf(s[4]) else 0)
    }
}

enum class End { NONE, CHECKMATE, STALEMATE }

/** Immutable position with full standard rules. */
class Position private constructor(
    private val b: ByteArray,
    val white: Boolean,
    /** Bits: 1 = white O-O, 2 = white O-O-O, 4 = black O-O, 8 = black O-O-O. */
    val castling: Int,
    /** Square a pawn just skipped over, or -1. */
    val ep: Int,
    val halfmove: Int,
    val fullmove: Int,
) {
    operator fun get(s: Int): Int = b[s].toInt()

    val legalMoves: List<Move> by lazy { pseudo().filter { legal(it) } }
    val inCheck: Boolean by lazy { attacked(king(white), !white) }
    val end: End by lazy { if (legalMoves.isNotEmpty()) End.NONE else if (inCheck) End.CHECKMATE else End.STALEMATE }
    val epLegal: Boolean by lazy { ep >= 0 && legalMoves.any { it.to == ep && abs(this[it.from]) == P && (it.from and 7) != (ep and 7) } }

    /** Identity for repetition counting. */
    val key: String by lazy { String(CharArray(64) { (b[it] + 70).toChar() }) + white + castling + if (epLegal) ep else -1 }

    private fun king(w: Boolean): Int { val k = (if (w) K else -K).toByte(); for (i in 0..63) if (b[i] == k) return i; return -1 }

    fun attacked(s: Int, byWhite: Boolean): Boolean {
        if (s < 0) return false
        val sg = if (byWhite) 1 else -1
        val f = s and 7; val r = s shr 3
        for (df in intArrayOf(-1, 1)) { val rr = r - sg; val ff = f + df; if (rr in 0..7 && ff in 0..7 && this[rr * 8 + ff] == sg * P) return true }
        for (d in KNIGHT) { val ff = f + d[0]; val rr = r + d[1]; if (ff in 0..7 && rr in 0..7 && this[rr * 8 + ff] == sg * N) return true }
        for (d in RAYS) { val ff = f + d[0]; val rr = r + d[1]; if (ff in 0..7 && rr in 0..7 && this[rr * 8 + ff] == sg * K) return true }
        for ((i, d) in RAYS.withIndex()) {
            var ff = f + d[0]; var rr = r + d[1]
            while (ff in 0..7 && rr in 0..7) {
                val p = this[rr * 8 + ff]
                if (p != 0) { if (p == sg * Q || p == sg * (if (i < 4) R else B)) return true; break }
                ff += d[0]; rr += d[1]
            }
        }
        return false
    }

    /** Squares the piece on [s] attacks or protects. */
    fun hits(s: Int): List<Int> {
        val p = this[s]; if (p == 0) return emptyList()
        val f = s and 7; val r = s shr 3; val out = ArrayList<Int>(16)
        fun at(ff: Int, rr: Int): Int? = if (ff in 0..7 && rr in 0..7) rr * 8 + ff else null
        when (abs(p)) {
            P -> for (df in intArrayOf(-1, 1)) at(f + df, r + if (p > 0) 1 else -1)?.let { out += it }
            N, K -> for (d in if (abs(p) == N) KNIGHT else RAYS) at(f + d[0], r + d[1])?.let { out += it }
            else -> for ((i, d) in RAYS.withIndex()) {
                if (abs(p) == R && i >= 4 || abs(p) == B && i < 4) continue
                var t = at(f + d[0], r + d[1]); var k = 1
                while (t != null) { out += t; if (this[t] != 0) break; k++; t = at(f + d[0] * k, r + d[1] * k) }
            }
        }
        return out
    }

    fun attackers(s: Int, byWhite: Boolean): List<Int> = (0..63).filter { this[it] != 0 && (this[it] > 0) == byWhite && s in hits(it) }

    fun isCapture(m: Move): Boolean = this[m.to] != 0 || (abs(this[m.from]) == P && m.to == ep)

    /** The same position with the other side to move: what would they do if nothing were done about it? */
    fun pass(): Position? = if (inCheck) null else Position(b, !white, castling, -1, halfmove + 1, fullmove + if (white) 0 else 1)

    /** The same position with some pieces taken off the board. Check [valid] before using it. */
    fun without(squares: List<Int>): Position { val n = b.copyOf(); for (s in squares) n[s] = 0; return Position(n, white, castling, -1, halfmove, fullmove) }

    /** A legal position to have: the side that just moved has not left its king in check, and play is not over. */
    val valid: Boolean get() = !attacked(king(!white), white) && legalMoves.isNotEmpty()

    private fun pseudo(): List<Move> {
        val out = ArrayList<Move>(48); val sg = if (white) 1 else -1
        for (s in 0..63) {
            val p = this[s]; if (p * sg <= 0) continue
            val f = s and 7; val r = s shr 3
            when (abs(p)) {
                P -> {
                    fun add(t: Int) { if (t shr 3 == (if (white) 7 else 0)) for (q in intArrayOf(Q, R, B, N)) out += Move(s, t, q) else out += Move(s, t) }
                    val one = s + 8 * sg
                    if (one in 0..63 && this[one] == 0) { add(one); if (r == (if (white) 1 else 6) && this[one + 8 * sg] == 0) out += Move(s, one + 8 * sg) }
                    for (df in intArrayOf(-1, 1)) { val ff = f + df; if (ff !in 0..7) continue; val t = (r + sg) * 8 + ff; if (t in 0..63 && (this[t] * sg < 0 || t == ep)) add(t) }
                }
                N, K -> for (d in if (abs(p) == N) KNIGHT else RAYS) { val ff = f + d[0]; val rr = r + d[1]; if (ff in 0..7 && rr in 0..7 && this[rr * 8 + ff] * sg <= 0) out += Move(s, rr * 8 + ff) }
                else -> for ((i, d) in RAYS.withIndex()) {
                    if (abs(p) == R && i >= 4 || abs(p) == B && i < 4) continue
                    var ff = f + d[0]; var rr = r + d[1]
                    while (ff in 0..7 && rr in 0..7) { val t = rr * 8 + ff; if (this[t] * sg > 0) break; out += Move(s, t); if (this[t] != 0) break; ff += d[0]; rr += d[1] }
                }
            }
        }
        val k = if (white) 4 else 60; val bits = if (white) castling and 3 else castling shr 2
        if (bits != 0 && this[k] == sg * K && !attacked(k, !white)) {
            if (bits and 1 != 0 && this[k + 3] == sg * R && this[k + 1] == 0 && this[k + 2] == 0 && !attacked(k + 1, !white)) out += Move(k, k + 2)
            if (bits and 2 != 0 && this[k - 4] == sg * R && this[k - 1] == 0 && this[k - 2] == 0 && this[k - 3] == 0 && !attacked(k - 1, !white)) out += Move(k, k - 2)
        }
        return out
    }

    private fun legal(m: Move): Boolean { val n = play(m); return !n.attacked(n.king(white), !white) }

    fun play(m: Move): Position {
        val n = b.copyOf(); val p = this[m.from]; val sg = if (white) 1 else -1
        var cap = this[m.to] != 0
        n[m.from] = 0; n[m.to] = (if (m.promo != 0) sg * m.promo else p).toByte()
        if (abs(p) == P && m.to == ep) { n[m.to - 8 * sg] = 0; cap = true }
        if (abs(p) == K && abs(m.to - m.from) == 2) {
            val rf = if (m.to > m.from) m.from + 3 else m.from - 4
            n[(m.from + m.to) / 2] = n[rf]; n[rf] = 0
        }
        var c = castling
        for (s in intArrayOf(m.from, m.to)) c = c and when (s) { 0 -> 2.inv(); 7 -> 1.inv(); 4 -> 3.inv(); 56 -> 8.inv(); 63 -> 4.inv(); 60 -> 12.inv(); else -> -1 }
        val skip = if (abs(p) == P && abs(m.to - m.from) == 16) (m.from + m.to) / 2 else -1
        return Position(n, !white, c, skip, if (cap || abs(p) == P) 0 else halfmove + 1, fullmove + if (white) 0 else 1)
    }

    fun san(m: Move): String {
        val p = abs(this[m.from]); val sb = StringBuilder()
        if (p == K && abs(m.to - m.from) == 2) sb.append(if (m.to > m.from) "O-O" else "O-O-O")
        else {
            val cap = this[m.to] != 0 || (p == P && m.to == ep)
            if (p == P) { if (cap) sb.append('a' + (m.from and 7)) } else {
                sb.append(" PNBRQK"[p])
                val rivals = legalMoves.filter { it.to == m.to && it.from != m.from && this[it.from] == this[m.from] }
                if (rivals.isNotEmpty()) {
                    val sameFile = rivals.any { it.from and 7 == m.from and 7 }; val sameRank = rivals.any { it.from shr 3 == m.from shr 3 }
                    if (!sameFile) sb.append('a' + (m.from and 7)) else if (!sameRank) sb.append('1' + (m.from shr 3)) else sb.append(sqName(m.from))
                }
            }
            if (cap) sb.append('x')
            sb.append(sqName(m.to)); if (m.promo != 0) sb.append('=').append(" PNBRQ"[m.promo])
        }
        val n = play(m)
        if (n.inCheck) sb.append(if (n.end == End.CHECKMATE) '#' else '+')
        return sb.toString()
    }

    /** "Queen to e1", "Knight takes f3", "Castles kingside". */
    fun describe(m: Move): String {
        val p = abs(this[m.from])
        if (p == K && abs(m.to - m.from) == 2) return if (m.to > m.from) "Castles kingside" else "Castles queenside"
        val cap = this[m.to] != 0 || (p == P && m.to == ep)
        return NAMES[p] + (if (cap) " takes " else " to ") + sqName(m.to) + if (m.promo != 0) ", becomes a ${NAMES[m.promo].lowercase()}" else ""
    }

    fun parseSan(s: String): Move? {
        val t = s.trimEnd('+', '#', '!', '?')
        return legalMoves.firstOrNull { san(it).trimEnd('+', '#') == t } ?: legalMoves.firstOrNull { it.uci == t }
    }

    fun fen(): String = buildString {
        for (r in 7 downTo 0) {
            var e = 0
            for (f in 0..7) { val p = this@Position[r * 8 + f]; if (p == 0) e++ else { if (e > 0) append(e); e = 0; append(if (p > 0) " PNBRQK"[p] else " pnbrqk"[-p]) } }
            if (e > 0) append(e); if (r > 0) append('/')
        }
        append(if (white) " w " else " b ")
        append((if (castling == 0) "-" else buildString { for (i in 0..3) if (castling shr i and 1 != 0) append("KQkq"[i]) }))
        append(' ').append(if (epLegal) sqName(ep) else "-").append(' ').append(halfmove).append(' ').append(fullmove)
    }

    companion object {
        private val NAMES = arrayOf("", "Pawn", "Knight", "Bishop", "Rook", "Queen", "King")
        private val KNIGHT = arrayOf(intArrayOf(1, 2), intArrayOf(2, 1), intArrayOf(2, -1), intArrayOf(1, -2), intArrayOf(-1, -2), intArrayOf(-2, -1), intArrayOf(-2, 1), intArrayOf(-1, 2))
        /** First four are rook directions, last four bishop directions. */
        private val RAYS = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1), intArrayOf(1, 1), intArrayOf(1, -1), intArrayOf(-1, 1), intArrayOf(-1, -1))
        const val START = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

        fun fromFen(fen: String): Position {
            val p = fen.trim().split(' '); val b = ByteArray(64); var r = 7; var f = 0
            for (ch in p[0]) when {
                ch == '/' -> { r--; f = 0 }
                ch.isDigit() -> f += ch - '0'
                else -> { val v = " pnbrqk".indexOf(ch.lowercaseChar()); require(v > 0 && f < 8 && r >= 0) { "Bad FEN" }; b[r * 8 + f] = (if (ch.isUpperCase()) v else -v).toByte(); f++ }
            }
            val c = p.getOrElse(2) { "-" }
            return Position(b, p.getOrElse(1) { "w" } == "w", "KQkq".foldIndexed(0) { i, a, x -> if (x in c) a or (1 shl i) else a },
                p.getOrElse(3) { "-" }.let { if (it == "-") -1 else sqOf(it) }, p.getOrNull(4)?.toIntOrNull() ?: 0, p.getOrNull(5)?.toIntOrNull() ?: 1)
        }
    }
}
