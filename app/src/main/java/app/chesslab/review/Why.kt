package app.chesslab.review

import app.chesslab.chess.B
import app.chesslab.chess.K
import app.chesslab.chess.Move
import app.chesslab.chess.N
import app.chesslab.chess.P
import app.chesslab.chess.Position
import app.chesslab.chess.Q
import app.chesslab.chess.R
import app.chesslab.chess.sqName
import app.chesslab.engine.Line
import kotlin.math.abs

/** What a good move can be for. [claim] is the answer as it appears in the guide's "why" question. */
enum class Kind(val claim: String) {
    MATE("It forces checkmate"),
    BACK("It takes back what was just captured"),
    WIN("It wins material"),
    STOP("It stops a threat"),
    DRAW("It forces a draw"),
    SAFE("It avoids losing material"),
    PAWN("It gets a passed pawn moving"),
    KING("It makes the king safer"),
    TRADE("It trades pieces while ahead"),
    ACTIVE("It puts a piece on a better square"),
    CENTRE("It fights for the centre"),
}

/** [text] says what actually happens on the board, with the line that proves it. */
data class Reason(val kind: Kind, val text: String)

/** What a line wins or loses for one side once the captures have settled. */
data class Haul(val net: Int, val won: List<Int>, val lost: List<Int>, val plies: Int)

/**
 * Explains moves from evidence: each claim is checked by playing the engine's line out on the board.
 * When nothing can be shown, it says nothing.
 */
object Why {
    private val NAME = arrayOf("", "pawn", "knight", "bishop", "rook", "queen", "king")
    private val VALUE = intArrayOf(0, 1, 3, 3, 5, 9, 0)
    fun value(p: Int) = VALUE[abs(p)]
    private fun piece(p: Int) = NAME[abs(p)]
    private fun side(w: Boolean) = if (w) "White" else "Black"
    private val NUMBER = arrayOf("no", "one", "two", "three", "four", "five", "six", "seven", "eight")

    fun balance(p: Position, white: Boolean): Int = (0..63).sumOf { s -> p[s].let { if (it == 0) 0 else if ((it > 0) == white) value(it) else -value(it) } }

    fun sans(from: Position, moves: List<Move>): List<String> { var p = from; return moves.map { m -> p.san(m).also { p = p.play(m) } } }

    /** "14…Qd6 15.Bd3 Nf6" */
    fun line(from: Position, moves: List<Move>): String {
        var w = from.white; var n = from.fullmove
        return sans(from, moves).mapIndexed { i, s -> ((if (w) "$n." else if (i == 0) "$n…" else "") + s).also { if (!w) n++; w = !w } }.joinToString(" ")
    }

    /**
     * Material change for [white] along a line. A moment counts as settled when no capture is hanging in the
     * air: the last move took nothing, or the next one takes nothing. A check can hide a capture still to come,
     * so a position in check does not count either. Returns the earliest settled moment from
     * which at least three quarters of the final gain (or loss) is there to stay.
     */
    fun haul(from: Position, moves: List<Move>, white: Boolean, limit: Int = 12): Haul {
        val ps = arrayListOf(from); val caps = ArrayList<Boolean>()
        for (m in moves.take(limit)) { val p = ps.last(); if (m !in p.legalMoves) break; caps += p.isCapture(m); ps += p.play(m) }
        val base = balance(from, white)
        val settled = (1 until ps.size).filter { k -> (!caps[k - 1] || (k < caps.size && !caps[k] && !ps[k].inCheck)) || ps[k].legalMoves.isEmpty() }
        if (settled.isEmpty()) return Haul(0, emptyList(), emptyList(), 0)
        val d = settled.associateWith { balance(ps[it], white) - base }; val end = d.getValue(settled.last())
        val at = if (end == 0) settled.last() else settled.first { k -> settled.filter { it >= k }.all { j -> if (end > 0) 4 * d.getValue(j) >= 3 * end else 4 * d.getValue(j) <= 3 * end } }
        val net = balance(ps[at], white) - base
        fun gone(w: Boolean): List<Int> = (Q downTo P).flatMap { t -> val v = if (w) t else -t; List(((0..63).count { from[it] == v } - (0..63).count { ps[at][it] == v }).coerceAtLeast(0)) { t } }
        val won = gone(!white).toMutableList(); val lost = gone(white).toMutableList()
        for (x in won.toList()) { val i = lost.indexOfFirst { VALUE[it] == VALUE[x] }; if (i >= 0) { lost.removeAt(i); won.remove(x) } }
        return Haul(net, won, lost, at)
    }

    /** "a rook", "the exchange", "two pawns", "a queen for a rook". */
    fun goods(won: List<Int>, lost: List<Int>): String {
        fun list(x: List<Int>): String {
            val parts = x.groupingBy { it }.eachCount().entries.sortedByDescending { VALUE[it.key] }.map { (t, n) -> if (n == 1) "a ${NAME[t]}" else "${NUMBER.getOrElse(n) { "$n" }} ${NAME[t]}s" }
            return if (parts.size < 2) parts.joinToString() else parts.dropLast(1).joinToString(", ") + " and " + parts.last()
        }
        if (won == listOf(R) && (lost == listOf(N) || lost == listOf(B))) return "the exchange (a rook for a ${NAME[lost[0]]})"
        return if (won.isEmpty()) "material" else if (lost.isEmpty()) list(won) else "${list(won)} for ${list(lost)}"
    }

    /** A piece taken on a guarded square begs the question: why not take back? Answers it from the engine's own reply. */
    private fun untaken(p: Position, line: List<Move>, haul: Haul): String? {
        if (haul.plies != 1 || line.size < 2 || !p.isCapture(line[0])) return null
        val n = p.play(line[0]); if (n.legalMoves.none { it.to == line[0].to }) return null
        return "Taking back is not ${if (n.white) "White" else "Black"}’s best: the engine prefers ${line(n, line.subList(1, 2))}."
    }

    /** Names the trick when the moved piece itself does the damage later in the line. */
    private fun trick(p: Position, line: List<Move>, haul: Haul): String? {
        val m = line[0]; val n = p.play(m); val w = p.white; val me = abs(n[m.to])
        val takes = line.drop(1).take(haul.plies - 1).filterIndexed { i, _ -> i % 2 == 1 }
        if (p.isCapture(m)) {
            val t = p[m.to]
            if (t != 0 && p.attackers(m.to, !w).isEmpty() && haul.plies <= 2) return "The ${piece(t)} on ${sqName(m.to)} had no defender."
            if (t != 0 && value(t) > VALUE[me] && VALUE[me] > 0 && abs(p[m.from]) == me) return "A ${NAME[me]} takes a ${piece(t)}."
        }
        val targets = n.hits(m.to).filter { s -> val q = n[s]; q != 0 && (q > 0) != w && (abs(q) == K || value(q) > VALUE[me] || (value(q) >= 3 && n.attackers(s, !w).isEmpty())) }
        if (targets.size >= 2 && takes.any { it.from == m.to && it.to in targets })
            return "It is a fork: the ${NAME[me]} attacks " + targets.sortedByDescending { if (abs(n[it]) == K) 99 else value(n[it]) }.take(2).joinToString(" and ") { "the ${piece(n[it])} on ${sqName(it)}" } + "."
        for (s in 0..63) {
            if (s == m.to || n[s] == 0 || (n[s] > 0) != w || abs(n[s]) !in intArrayOf(B, R, Q) || p[s] != n[s]) continue
            val fresh = (n.hits(s) - p.hits(s).toSet()).firstOrNull { t -> n[t] != 0 && (n[t] > 0) != w && (abs(n[t]) == K || value(n[t]) >= 3) } ?: continue
            if (abs(n[fresh]) == K || takes.any { it.from == s && it.to == fresh }) return "It uncovers an attack by the ${piece(n[s])} on the ${piece(n[fresh])}."
        }
        return null
    }

    private fun passed(p: Position, s: Int): Boolean {
        val w = p[s] > 0; val f = s and 7; val r = s shr 3
        return (0..63).none { t -> p[t] == (if (w) -P else P) && abs((t and 7) - f) <= 1 && (if (w) (t shr 3) > r else (t shr 3) < r) }
    }

    /** Mate the line gives to [white], in moves. */
    private fun mate(l: Line?, white: Boolean): Int? = l?.score?.mate?.let { if (white) it else -it }?.takeIf { it > 0 }

    private fun times(n: Int) = if (n == 1) "at once" else "in ${NUMBER.getOrElse(n) { "$n" }} moves"

    /**
     * Everything that can be shown about [best], strongest first.
     * [prev] is the move before it, [threat] is what the opponent would do if given a free move,
     * [played] is the line that follows the game move, and [cost] what that move gave away (0 to 100).
     */
    fun reasons(p: Position, best: Line, prev: Move?, prevWasCapture: Boolean, threat: Line?, played: Line?, cost: Double = 0.0): List<Reason> {
        val w = p.white; val m = best.moves[0]; val san = p.san(m); val n = p.play(m); val out = ArrayList<Reason>()
        val h = haul(p, best.moves, w)
        mate(best, w)?.let { k -> out += Reason(Kind.MATE, "$san forces checkmate ${times(k)}: ${line(p, best.moves.take(minOf(2 * k - 1, 9)))}.") }
        if (prevWasCapture && prev != null && prev.to == m.to && p.isCapture(m)) {
            val t = p[m.to]; out += Reason(Kind.BACK, "$san takes back on ${sqName(m.to)}. " + if (played != null && haul(p, played.moves, w).net < h.net) "Without it, ${side(w)} is simply a ${piece(t)} down." else "It restores the material.")
        }
        val backed = out.any { it.kind == Kind.BACK }
        if (h.net >= 1 && !backed) out += Reason(Kind.WIN, "$san wins ${goods(h.won, h.lost)}: ${line(p, best.moves.take(h.plies.coerceAtLeast(1)))}." + ((trick(p, best.moves, h) ?: untaken(p, best.moves, h))?.let { " $it" } ?: ""))
        val stop = danger(p, threat); val scare = if (stop != null) haul(p.pass()!!, threat!!.moves, !w, 8).net else 0
        if (stop != null && h.net >= -1 && best.moves.getOrNull(1) != threat?.moves?.get(0)) out += Reason(Kind.STOP, "$stop $san deals with it.")
        val me = abs(p[m.from]); val foes = p.attackers(m.from, !w)
        val loose = me in N..Q && foes.isNotEmpty() && (p.attackers(m.from, w).isEmpty() || foes.minOf { VALUE[abs(p[it])].let { v -> if (v == 0) 99 else v } } < VALUE[me])
        val punish = played?.moves?.getOrNull(1)
        if (loose && h.net >= -1 && best.moves.getOrNull(1)?.to != m.to) out += Reason(Kind.SAFE, "$san saves the ${NAME[me]}, which was under attack from the ${piece(p[foes.minByOrNull { value(p[it]) }!!])} on ${sqName(foes.minByOrNull { value(p[it]) }!!)}.")
        else if (played != null && played.moves[0] != m) {
            val bad = haul(p, played.moves, w)
            if (bad.net <= -1 && h.net - bad.net >= 1 && h.net >= -1 && mate(best, w) == null) out += Reason(Kind.SAFE, "$san avoids a loss. The game move gives away ${goods(bad.lost, bad.won)}.")
        }
        // The reply that punishes the game move no longer works, because its square is now covered.
        if (stop == null && h.net < 1 && punish != null && cost >= 7 && !p.play(played.moves[0]).isCapture(punish) && p.attackers(punish.to, w).isEmpty() && n.attackers(punish.to, w).isNotEmpty())
            out += Reason(Kind.STOP, "$san guards ${sqName(punish.to)} and keeps out ${line(p.play(played.moves[0]), listOf(punish))}, the reply that makes ${p.san(played.moves[0])} a mistake.")
        val checks = best.moves.take(7).let { l -> var q = p; l.filterIndexed { i, x -> q = q.play(x); i % 2 == 0 && !q.inCheck }.isEmpty() && l.size >= 4 }
        if (checks && best.score.cp != null && abs(best.score.cp) <= 20) out += Reason(Kind.DRAW, "$san forces a draw by perpetual check: ${line(p, best.moves.take(5))}.")
        val own = (0..63).filter { n[it] == (if (w) P else -P) && passed(n, it) }
        if (me == P && m.to in own) out += Reason(Kind.PAWN, if (p[m.from] != 0 && passed(p, m.from)) "$san pushes the passed pawn. No enemy pawn can stop it any more." else "$san creates a passed pawn on ${sqName(m.to)}.")
        if (me == K && abs(m.to - m.from) == 2) out += Reason(Kind.KING, "$san gets the king out of the centre and brings the rook into play.")
        else if (me == K && !p.inCheck && n.attackers(m.to, !w).isEmpty() && near(p, m.from, !w) > near(n, m.to, !w) && balance(p, w) + 30 > 0 && heavy(p, !w)) out += Reason(Kind.KING, "$san steps away from the pieces aimed at the king.")
        if (p.isCapture(m) && balance(p, w) >= 2 && best.moves.size > 1 && best.moves[1].to == m.to && h.net == 0) out += Reason(Kind.TRADE, "$san trades pieces. ${side(w)} is already ahead in material, and each trade makes that count for more.")
        if (me in N..Q && !p.isCapture(m)) {
            val was = p.hits(m.from).count { p[it] == 0 || (p[it] > 0) != w }; val now = n.hits(m.to).count { n[it] == 0 || (n[it] > 0) != w }
            val rank = if (w) m.from shr 3 else 7 - (m.from shr 3)
            val file = m.to and 7; val open = (0..7).none { abs(n[it * 8 + file]) == P }
            when {
                me == R && open && (m.from and 7) != file -> out += Reason(Kind.ACTIVE, "$san puts the rook on the open ${'a' + file}-file, where no pawn blocks it.")
                me == N && outpost(n, m.to) -> out += Reason(Kind.ACTIVE, "$san plants the knight on ${sqName(m.to)}, protected by a pawn and out of reach of enemy pawns.")
                now - was >= 2 -> out += Reason(Kind.ACTIVE, (if (rank == 0 && me != R) "$san brings the ${NAME[me]} into the game" else "$san improves the ${NAME[me]}") + ": it reaches $now squares from ${sqName(m.to)}, up from $was.")
            }
        }
        if (me == P && m.to in intArrayOf(27, 28, 35, 36) && !p.isCapture(m)) out += Reason(Kind.CENTRE, "$san takes space in the centre" + (n.hits(m.to).firstOrNull { n[it] == (if (w) -P else P) }?.let { " and challenges the pawn on ${sqName(it)}." } ?: "."))
        // A threat bigger than the gain is the better explanation of the move.
        val kept = out.distinctBy { it.kind }.sortedBy { if (it.kind == Kind.STOP && scare > h.net && mate(best, w) == null && !backed) 0 else it.kind.ordinal + 1 }
        // "A better square" does not explain why everything else throws the game away.
        return if (cost >= 12 && kept.isNotEmpty() && kept[0].kind >= Kind.PAWN && me != K) emptyList() else kept
    }

    private fun near(p: Position, k: Int, byWhite: Boolean) = (0..63).count { s -> p[s] != 0 && (p[s] > 0) == byWhite && p.hits(s).any { maxOf(abs((it and 7) - (k and 7)), abs((it shr 3) - (k shr 3))) <= 1 } }
    private fun heavy(p: Position, w: Boolean) = (0..63).any { p[it] == (if (w) Q else -Q) }

    private fun outpost(p: Position, s: Int): Boolean {
        val w = p[s] > 0; val f = s and 7; val r = s shr 3; if ((if (w) r else 7 - r) !in 3..5) return false
        if (p.attackers(s, w).none { abs(p[it]) == P }) return false
        return (0..63).none { t -> p[t] == (if (w) -P else P) && abs((t and 7) - f) == 1 && (if (w) (t shr 3) > r else (t shr 3) < r) }
    }

    /** "White was threatening 15.Bxh7+, winning a pawn." Null when a free move would bring nothing concrete. */
    fun danger(p: Position, threat: Line?): String? {
        val q = p.pass() ?: return null; if (threat == null || threat.moves.isEmpty()) return null
        val san = q.san(threat.moves[0]); val who = side(q.white)
        mate(threat, q.white)?.let { k -> if (k <= 4) return "$who was threatening ${if (k == 1) san else "$san, with checkmate ${times(k)}"}." }
        val h = haul(q, threat.moves, q.white, 8)
        return if (h.net >= 2) "$who was threatening $san, winning ${goods(h.won, h.lost)}." else null
    }

    private val STANDING = arrayOf("a losing position", "a clearly worse position", "a slightly worse position", "a level position", "a slightly better position", "a clearly better position", "a winning position")
    private fun standing(cp: Int?, mate: Int?, w: Boolean): Int {
        val v = (mate?.let { if (it > 0) 9999 else -9999 } ?: cp ?: 0) * if (w) 1 else -1
        return when { v >= 300 -> 3; v >= 120 -> 2; v >= 50 -> 1; v > -50 -> 0; v > -120 -> -1; v > -300 -> -2; else -> -3 }
    }

    /** What is wrong with a move, given the line that punishes it. Never names the better move unless [reveal]. */
    fun fault(p: Position, bad: Line, best: Line, threat: Line?, reveal: Boolean): String {
        val w = p.white; val m = bad.moves[0]; val san = p.san(m); val n = p.play(m); val rest = bad.moves.drop(1)
        mate(bad, !w)?.let { k -> return if (rest.isEmpty()) "$san walks into checkmate." else "$san allows checkmate ${times(k)}: ${line(n, rest.take(minOf(2 * k - 1, 9)))}." }
        val b = haul(p, bad.moves, w); val g = haul(p, best.moves, w)
        if (b.net <= -1 && b.net < g.net && rest.isNotEmpty()) return "$san loses ${goods(b.lost, b.won)}: ${line(n, rest.take((b.plies - 1).coerceAtLeast(1)))}."
        mate(best, w)?.let { k -> return if (reveal) "$san lets the king off. ${p.san(best.moves[0])} was checkmate ${times(k)}." else "$san misses a forced checkmate." }
        if (g.net >= 1 && g.net > b.net) return if (reveal) "$san misses the chance to win ${goods(g.won, g.lost)}." else "$san misses a chance to win material."
        if (rest.isNotEmpty() && rest[0] == threat?.moves?.firstOrNull()) danger(p, threat)?.let { return "$san does nothing about the threat. $it" }
        val was = standing(best.score.cp, best.score.mate, w); val now = standing(bad.score.cp, bad.score.mate, w); val proof = if (rest.isEmpty()) "." else ": ${line(n, rest.take(3))}."
        return if (was != now) "$san turns ${STANDING[was + 3]} into ${STANDING[now + 3]}$proof" else "$san makes the task harder$proof"
    }

    /**
     * The correct claim and two that are not true of this move. Anything that might be argued for is left out,
     * so there is only one right answer.
     */
    fun options(p: Position, best: Line, reasons: List<Reason>, threat: Line?, seed: Int): List<Kind> {
        val right = reasons.firstOrNull()?.kind ?: return emptyList()
        val w = p.white; val m = best.moves[0]; val n = p.play(m); val me = abs(p[m.from])
        val arguable = reasons.map { it.kind }.toMutableSet()
        if (haul(p, best.moves, w).net >= 1) { arguable += Kind.WIN; arguable += Kind.SAFE }
        if (danger(p, threat) != null || p.inCheck) { arguable += Kind.STOP; arguable += Kind.SAFE }
        if (right == Kind.STOP || right == Kind.SAFE || right == Kind.BACK || right == Kind.DRAW) { arguable += Kind.STOP; arguable += Kind.SAFE; arguable += Kind.BACK; arguable += Kind.WIN }
        if (me == K || p.inCheck) arguable += Kind.KING
        if (me != P && !p.isCapture(m) && n.hits(m.to).size > p.hits(m.from).size) arguable += Kind.ACTIVE
        if (me == P || (m.to and 7) in 2..5 && (m.to shr 3) in 2..5) arguable += Kind.CENTRE
        if (me == P) arguable += Kind.PAWN
        if (p.isCapture(m)) { arguable += Kind.TRADE; arguable += Kind.BACK }
        if (n.inCheck) arguable += Kind.MATE
        val wrong = listOf(Kind.WIN, Kind.STOP, Kind.ACTIVE, Kind.KING, Kind.TRADE, Kind.CENTRE, Kind.MATE, Kind.PAWN, Kind.BACK).filter { it !in arguable }
        if (wrong.size < 2) return emptyList()
        val k = seed % (wrong.size.coerceAtMost(4) - 1).coerceAtLeast(1)
        val three = listOf(right, wrong[k], wrong[k + 1])
        return List(3) { three[(it + seed) % 3] }
    }
}
