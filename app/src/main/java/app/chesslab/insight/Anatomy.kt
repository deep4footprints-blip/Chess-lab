package app.chesslab.insight

import app.chesslab.chess.B
import app.chesslab.chess.K
import app.chesslab.chess.Move
import app.chesslab.chess.N
import app.chesslab.chess.P
import app.chesslab.chess.Position
import app.chesslab.chess.Q
import app.chesslab.chess.R
import app.chesslab.chess.sqName
import kotlin.math.abs

internal fun file(s: Int) = s and 7
/** Rank as one side sees it: 0 is its own back rank. */
internal fun rank(s: Int, w: Boolean) = if (w) s shr 3 else 7 - (s shr 3)
internal fun sq(f: Int, r: Int, w: Boolean) = (if (w) r else 7 - r) * 8 + f
internal fun fileName(f: Int) = "${'a' + f}-file"
internal fun side(w: Boolean) = if (w) "White" else "Black"
internal val PIECE = arrayOf("", "pawn", "knight", "bishop", "rook", "queen", "king")
internal fun gap(a: Int, b: Int) = maxOf(abs(file(a) - file(b)), abs((a shr 3) - (b shr 3)))
private fun light(s: Int) = (file(s) + (s shr 3)) % 2 == 1
internal fun and(x: List<String>) = if (x.size < 2) x.joinToString() else x.dropLast(1).joinToString(", ") + " and " + x.last()

enum class Flaw { ISOLATED, BACKWARD, DOUBLED, LOOSE, HOLE, KING }

/** Something in [white]'s camp that the other side can play against. */
data class Weak(val white: Boolean, val sq: Int, val flaw: Flaw, val weight: Double, val text: String)

/** A pawn move that attacks an enemy pawn and so opens the game: [from] to [to], hitting [hits]. */
data class Lever(val white: Boolean, val from: Int, val to: Int, val hits: Int, val steps: Int, val backed: Int, val guarded: Int)

/** A square a piece can settle on, with the way there. */
data class Post(val white: Boolean, val piece: Int, val from: Int, val to: Int, val route: List<Int>, val weight: Double)

enum class Centre { OPEN, CLOSED, TENSION, QUIET, HALF }

/** One side's half of the facts. Everything here is read off the board; nothing is an opinion. */
class Camp(private val p: Position, val white: Boolean) {
    private val w = white
    private fun own(s: Int, t: Int) = p[s] == if (w) t else -t
    val pawns = (0..63).filter { own(it, P) }
    val foes = (0..63).filter { p[it] == if (w) -P else P }
    val king = (0..63).first { own(it, K) }
    val knights = (0..63).filter { own(it, N) }
    val bishops = (0..63).filter { own(it, B) }
    val rooks = (0..63).filter { own(it, R) }
    val queens = (0..63).filter { own(it, Q) }
    val minors = knights + bishops
    val pieces = minors + rooks + queens

    fun on(f: Int) = pawns.filter { file(it) == f }
    fun isolated(s: Int) = pawns.none { abs(file(it) - file(s)) == 1 }
    fun doubled(s: Int) = pawns.any { it != s && file(it) == file(s) }
    fun passed(s: Int) = foes.none { abs(file(it) - file(s)) <= 1 && rank(it, w) > rank(s, w) } && pawns.none { file(it) == file(s) && rank(it, w) > rank(s, w) }
    /** No enemy pawn in front of it, so heavy pieces can look straight at it. */
    fun exposed(s: Int) = foes.none { file(it) == file(s) && rank(it, w) > rank(s, w) }
    fun pawnGuards(s: Int) = pawns.count { rank(it, w) == rank(s, w) - 1 && abs(file(it) - file(s)) == 1 }
    /** Could a pawn of this side ever protect or attack [s] from behind? */
    fun canGuard(s: Int) = pawns.any { abs(file(it) - file(s)) == 1 && rank(it, w) < rank(s, w) }
    /** Nobody beside or behind it, and the way forward is controlled by an enemy pawn. */
    fun backward(s: Int): Boolean {
        if (isolated(s) || passed(s) || rank(s, w) > 4) return false
        if (pawns.any { it != s && abs(file(it) - file(s)) == 1 && rank(it, w) <= rank(s, w) }) return false
        val stop = sq(file(s), rank(s, w) + 1, w)
        return foes.any { abs(file(it) - file(s)) == 1 && rank(it, w) == rank(stop, w) + 1 }
    }
    fun guards(s: Int) = p.attackers(s, w).size
    val islands = (0..7).count { f -> on(f).isNotEmpty() && (f == 0 || on(f - 1).isEmpty()) }
    val castled = rank(king, w) <= 1 && (file(king) >= 6 || file(king) <= 2)
    val kingWing = if (file(king) >= 5) 1 else if (file(king) <= 2) -1 else 0
    val canCastle = (if (w) p.castling and 3 else p.castling shr 2) != 0
    /** Minor pieces that have not moved off the back rank. */
    val asleep = minors.filter { rank(it, w) == 0 && (if (abs(p[it]) == N) file(it) in intArrayOf(1, 6) else file(it) in intArrayOf(2, 5)) }
    fun mobility(s: Int) = p.hits(s).count { t -> (p[t] == 0 || (p[t] > 0) != w) && foes.none { f -> t in p.hits(f) } }

    /** Ground won in the middle: how far the c-, d-, e- and f-pawns have got. */
    val space = (2..5).sumOf { f -> on(f).maxOfOrNull { rank(it, w) } ?: 1 }
}

class Anatomy(val p: Position) {
    val white = Camp(p, true); val black = Camp(p, false)
    fun camp(w: Boolean) = if (w) white else black
    private val minorCount = white.minors.size + black.minors.size
    private val heavy = (white.rooks.size + black.rooks.size) * 5 + (white.queens.size + black.queens.size) * 9 + minorCount * 3
    val endgame = white.queens.isEmpty() && black.queens.isEmpty() && heavy <= 32 || heavy <= 24
    val opening = !endgame && p.fullmove <= 16 && white.asleep.size + black.asleep.size >= 3
    val queensOn = white.queens.isNotEmpty() && black.queens.isNotEmpty()

    /** Pawns locked head to head on the c- to f-files. */
    val rams = white.pawns.filter { p[it + 8] == -P }
    val centre: Centre = run {
        val tense = white.pawns.any { s -> file(s) in 2..5 && p.hits(s).any { p[it] == -P && file(it) in 2..5 } }
        val mid = (white.pawns + black.pawns).count { file(it) in 3..4 }; val stuck = rams.count { file(it) in 2..5 }; val core = rams.count { file(it) in 3..4 }
        when { core == 2 || core == 1 && stuck >= 2 && !tense -> Centre.CLOSED; tense -> Centre.TENSION; mid <= 1 -> Centre.OPEN; core == 1 && mid == 4 -> Centre.QUIET; else -> Centre.HALF }
    }
    val openFiles = (0..7).filter { white.on(it).isEmpty() && black.on(it).isEmpty() }
    fun halfOpen(w: Boolean) = (0..7).filter { camp(w).on(it).isEmpty() && camp(!w).on(it).isNotEmpty() }

    // ---- weak points

    fun weaknesses(w: Boolean): List<Weak> {
        val c = camp(w); val o = camp(!w); val out = ArrayList<Weak>(); val n = { s: Int -> sqName(s) }
        val heavyFoe = o.rooks.isNotEmpty() || o.queens.isNotEmpty()
        for (s in c.pawns) {
            val exposed = c.exposed(s); val hit = p.attackers(s, !w).size; val held = c.guards(s); val front = if (rank(s, w) < 7) sq(file(s), rank(s, w) + 1, w) else s
            val base = (if (exposed && heavyFoe) .5 else .1) + .25 * hit - .1 * held + (if (endgame) .2 else 0.0) + if (file(s) in 2..5) .15 else 0.0
            if (c.pawnGuards(s) > 0 && !c.isolated(s)) continue
            when {
                c.isolated(s) -> {
                    val blocked = rank(front, w) in 2..5 && file(s) in 1..6
                    val neighbours = listOf(file(s) - 1, file(s) + 1).filter { it in 0..7 }.joinToString(" or ") { "${'a' + it}-" }
                    val twin = if (c.doubled(s)) "isolated and doubled" else "isolated"
                    if (!c.passed(s) || o.minors.isNotEmpty()) out += Weak(w, s, Flaw.ISOLATED, base + .45 + if (c.doubled(s)) .2 else 0.0, "The pawn on ${n(s)} is $twin. There is no ${neighbours}pawn left to protect it, so pieces have to" + when { exposed && heavyFoe && blocked -> ", and ${side(!w)} can both attack it down the ${fileName(file(s))} and park a piece in front of it on ${n(front)}."; exposed && heavyFoe -> ", and it stands on a file where ${side(!w)}’s rooks can reach it."; else -> ". It is shielded from rooks for now, so it matters most if the game opens or pieces come off." })
                }
                c.backward(s) -> out += Weak(w, s, Flaw.BACKWARD, base + if (exposed) .45 else .1, if (!exposed && front in c.foes) "The pawn on ${n(s)} is fixed, and no pawn is left to protect it. If it falls, what stands on it falls too." else "The pawn on ${n(s)} is backward. Its neighbours have gone ahead, and it cannot step to ${n(front)} without being taken by a pawn" + if (exposed) ". On the half-open ${fileName(file(s))} it is a fixed target." else ".")
                c.doubled(s) && exposed && rank(s, w) <= 4 && c.pawns.none { it != s && file(it) == file(s) && rank(it, w) > rank(s, w) } && hit > 0 -> out += Weak(w, s, Flaw.DOUBLED, base + .15, "The doubled pawn on ${n(s)} cannot be protected by another pawn without giving something up.")
                hit >= held && hit > 0 && p.white != w -> out += Weak(w, s, Flaw.LOOSE, base + .35, "The pawn on ${n(s)} is attacked ${times(hit)} and protected ${if (held == 0) "by nothing" else times(held)}.")
            }
        }
        // Squares no pawn of this side can ever cover again, and that an enemy piece can really use
        for (f in 1..6) for (r in 2..4) {
            val s = sq(f, r, w); if (c.canGuard(s) || p[s] != 0 && (p[s] > 0) == w && abs(p[s]) == P) continue
            val supported = o.pawnGuards(s) > 0; val post = posts(!w).filter { it.to == s }.maxByOrNull { it.weight } ?: continue
            val near = gap(s, c.king) <= 2; val there = post.from == s
            val weight = .35 + (if (f in 2..5) .2 else 0.0) + (if (supported) .25 else 0.0) + (if (there) .25 else .1 * (3 - post.route.size)) + (if (near) .15 else 0.0) - .12 * c.minors.count { s in p.hits(it) } - if (r == 4) .15 else 0.0
            if (weight >= .55) out += Weak(w, s, Flaw.HOLE, weight, "${n(s)} is a hole. No ${side(w)} pawn can ever chase a piece away from it" + (if (there) ", and a ${PIECE[post.piece]} already sits there." else ", and a ${side(!w)} ${PIECE[post.piece]} can get there" + (if (post.route.size == 1) " in one move." else " by ${post.route.joinToString("–") { n(it) }}.")))
        }
        king(w)?.let { out += it }
        return out.filter { it.weight >= .45 }.sortedByDescending { it.weight }.distinctBy { it.sq }.take(5)
    }

    private fun times(n: Int) = when (n) { 1 -> "once"; 2 -> "twice"; else -> "$n times" }

    // ---- kings

    /** How exposed a king is, 0 = safe. Counts missing cover, open lines, and who is aimed at it against who defends. */
    fun danger(w: Boolean): Double {
        val c = camp(w); val o = camp(!w); if (endgame) return 0.0
        val f = file(c.king); var d = 0.0
        val files = (f - 1..f + 1).filter { it in 0..7 }
        for (x in files) { val q = c.on(x).filter { rank(it, w) > rank(c.king, w) }; d += if (q.isEmpty()) (if (o.on(x).isEmpty()) .5 else .4) else if (q.minOf { rank(it, w) } - rank(c.king, w) > 2) .25 else if (q.minOf { rank(it, w) } >= 3) .12 else 0.0 }
        if (!c.castled && (file(c.king) in 3..4) && centre != Centre.CLOSED) d += if (c.canCastle) .25 else .7
        d += .28 * attackers(w).size - .12 * (0..63).count { s -> p[s] != 0 && (p[s] > 0) == w && abs(p[s]) in N..B && p.hits(s).any { gap(it, c.king) <= 1 } }
        d += files.sumOf { x -> o.on(x).count { rank(it, !w) >= 4 } } * .15
        return (if (o.queens.isEmpty()) d * .45 else d).coerceAtLeast(0.0)
    }

    /** Enemy pieces that look at a square beside the king. */
    fun attackers(w: Boolean): List<Int> { val k = camp(w).king; return camp(!w).pieces.filter { s -> p.hits(s).any { gap(it, k) <= 1 } } }

    private fun king(w: Boolean): Weak? {
        val d = danger(w); if (d < .75) return null
        val c = camp(w); val o = camp(!w); val f = file(c.king); val why = ArrayList<String>()
        val bare = (f - 1..f + 1).filter { x -> x in 0..7 && c.on(x).none { rank(it, w) > rank(c.king, w) } }
        if (file(c.king) in 3..4 && !c.castled) why += if (c.canCastle) "has not castled yet" else "is stuck in the centre"
        if (bare.isNotEmpty()) why += "has no pawn in front on the ${and(bare.map { "${'a' + it}" })}-file" + if (bare.size > 1) "s" else ""
        val a = attackers(w); if (a.isNotEmpty()) why += "has ${if (a.size == 1) "a ${PIECE[abs(p[a[0]])]}" else "${NUMBER[a.size.coerceAtMost(8)]} ${side(!w)} pieces"} aimed at the squares around it"
        val storm = (f - 1..f + 1).filter { it in 0..7 }.flatMap { o.on(it) }.filter { rank(it, !w) >= 4 }; if (storm.isNotEmpty() && why.size < 3) why += "has a pawn coming at it on ${sqName(storm.maxByOrNull { rank(it, !w) }!!)}"
        return if (why.isEmpty()) null else Weak(w, c.king, Flaw.KING, d * .8, "${side(w)}’s king ${and(why)}.")
    }

    // ---- outposts and routes

    private val postCache = HashMap<Boolean, List<Post>>()

    /** Squares where a minor piece is safe from enemy pawns for good, in or next to enemy ground, and how to get there. */
    fun posts(w: Boolean): List<Post> = postCache.getOrPut(w) {
        val c = camp(w); val o = camp(!w); val out = ArrayList<Post>()
        for (from in c.minors) {
            val t = abs(p[from]); val seen = HashMap<Int, List<Int>>(); seen[from] = emptyList(); var edge = listOf(from)
            for (step in 1..3) {
                val next = ArrayList<Int>()
                for (a in edge) for (b in reach(t, a, from, w)) if (b !in seen && (p.attackers(b, !w).isEmpty() || p.attackers(b, w).any { it != from })) { seen[b] = seen.getValue(a) + b; next += b }
                edge = next
            }
            for ((s, way) in seen) {
                if (rank(s, w) !in 3..5 || file(s) !in 1..6 || o.canGuard(s)) continue
                val held = c.pawnGuards(s) > 0; if (!held && (t == B || p.attackers(s, w).none { it != from })) continue
                val v = (if (held) 1.0 else .6) + (if (file(s) in 2..5) .2 else 0.0) + (if (rank(s, w) >= 4) .2 else 0.0) + (if (gap(s, o.king) <= 3) .15 else 0.0) + (if (t == N) .2 else -.1) - .15 * (way.size - 1).coerceAtLeast(0) - if (o.minors.any { s in p.hits(it) }) .15 else 0.0
                out += Post(w, t, from, s, way, v)
            }
        }
        out.sortedByDescending { it.weight }
    }

    /** One safe step for a piece of type [t] from [a], with the piece itself lifted off its first square [start]. */
    fun reach(t: Int, a: Int, start: Int, w: Boolean): List<Int> {
        val o = camp(!w); val out = ArrayList<Int>()
        fun free(s: Int) = p[s] == 0 || s == start
        fun take(s: Int) { if (o.pawnGuards(s) == 0) out += s }
        if (t == N) { for (df in -2..2) for (dr in -2..2) if (abs(df * dr) == 2) { val f = file(a) + df; val r = (a shr 3) + dr; if (f in 0..7 && r in 0..7 && free(r * 8 + f)) take(r * 8 + f) } }
        else for (df in -1..1) for (dr in -1..1) {
            if (df == 0 && dr == 0 || t == B && df * dr == 0 || t == R && df * dr != 0) continue
            var f = file(a) + df; var r = (a shr 3) + dr
            while (f in 0..7 && r in 0..7 && free(r * 8 + f)) { take(r * 8 + f); f += df; r += dr }
        }
        return out
    }

    // ---- pawn breaks

    /** Pawn moves that would challenge an enemy pawn, at most two steps away with a clear path. */
    fun levers(w: Boolean): List<Lever> {
        val c = camp(w); val o = camp(!w); val out = ArrayList<Lever>()
        for (s in c.pawns) {
            var t = s; var steps = 0
            while (steps < 3 && rank(t, w) < 6) {
                t = sq(file(t), rank(t, w) + 1, w); if (p[t] != 0) break
                steps += if (rank(s, w) == 1 && rank(t, w) == 3) 0 else 1
                if (steps > 2) break
                val hit = p_hits(t, w).filter { p[it] == if (w) -P else P }; if (hit.isEmpty()) continue
                out += Lever(w, s, t, hit.maxByOrNull { if (file(it) in 3..4) 1 else 0 }!!, steps, p.attackers(t, w).count { abs(p[it]) != P || file(it) != file(s) } , p.attackers(t, !w).size)
            }
        }
        return out.sortedByDescending { l -> (if (file(l.hits) in 3..4) 1.0 else if (file(l.hits) in 2..5) .7 else .2) - .2 * l.steps + .1 * (l.backed - l.guarded) + if (o.pawns.any { it != l.hits && l.hits in p.hits(it) }) .0 else .1 }
    }
    private fun p_hits(s: Int, w: Boolean) = listOf(-1, 1).mapNotNull { d -> val f = file(s) + d; if (f in 0..7 && rank(s, w) < 7) sq(f, rank(s, w) + 1, w) else null }

    // ---- bishops

    /** Own pawns on a bishop's colour that are stuck, or that stand in the centre: they are what makes a bishop bad. */
    fun cage(s: Int): List<Int> {
        val w = p[s] > 0; val c = camp(w); val o = camp(!w)
        return c.pawns.filter { q -> light(q) == light(s) && file(q) in 2..5 && rank(q, w) >= 2 && sq(file(q), rank(q, w) + 1, w).let { f -> p[f] != 0 && (p[f] > 0) != w || o.pawnGuards(f) > 0 && c.pawnGuards(f) == 0 } }
    }
    /** At least two such pawns, with the bishop behind them rather than outside the chain, and little room as a result. */
    fun badBishop(s: Int): Boolean { val w = p[s] > 0; val c = camp(w); val k = cage(s); return k.size >= 2 && k.any { rank(it, w) > rank(s, w) } && c.mobility(s) <= 5 && (p.hits(s).any { it in c.pawns }) }
    private fun two(c: Camp) = c.bishops.map { light(it) }.toSet().size == 2
    /** The side that alone has two bishops, or null. */
    val bishopPair: Boolean? = if (two(white) && !two(black)) true else if (two(black) && !two(white)) false else null
    val oppositeBishops = white.bishops.size == 1 && black.bishops.size == 1 && light(white.bishops[0]) != light(black.bishops[0])
    val oppositeCastling = queensOn && white.kingWing * black.kingWing == -1

    companion object { internal val NUMBER = arrayOf("no", "one", "two", "three", "four", "five", "six", "seven", "eight") }
}

/** A pawn on [s] seen as it would stand: used for the arrows that show a route. */
internal fun arrows(from: Int, route: List<Int>): List<Move> = (listOf(from) + route).zipWithNext().map { (a, b) -> Move(a, b) }
