package app.chesslab.insight

import app.chesslab.domain.Color

enum class Motif(val label: String) {
    MATE("Checkmate"),
    MATE_THREAT("Mating attack"),
    FORK("Fork"),
    PIN("Pin"),
    SKEWER("Skewer"),
    DISCOVERED("Discovered attack"),
    HANGING("Hanging piece"),
    WINS_MATERIAL("Wins material"),
    LOSES_MATERIAL("Loses material"),
    CHECK("Check"),
    PROMOTION("Promotion"),
    PASSED_PAWN("Passed pawn"),
    BACK_RANK("Back-rank weakness"),
    KING_SAFETY("King safety"),
    DEVELOPMENT("Development"),
    CENTER("Centre control"),
    CASTLING("Castling"),
    TRADE("Trade"),
    OUTPOST("Outpost"),
    OPEN_FILE("Open file"),
    PAWN_STRUCTURE("Pawn structure"),
    ONLY_MOVE("Only move"),
    TIME_TROUBLE("Time trouble"),
}

data class Hit(val target: Int, val piece: Char)

/** Outcome of playing a line: material balance change for [perspective] and pieces lost by each side. */
data class LineOutcome(
    val materialDelta: Int,
    val lostByPerspective: List<Char>,
    val lostByOpponent: List<Char>,
    val plies: Int,
    val final: Pos,
)

object Tactics {
    /** Pieces of [c] (not the king) that the opponent can win: attacked and undefended, or attacked by something cheaper. */
    fun hanging(p: Pos, c: Color): List<Hit> = p.piecesOf(c).mapNotNull { s ->
        val pc = p.at(s)
        if (pc.lowercaseChar() == 'k') return@mapNotNull null
        val attackers = p.attackers(s, c.opposite())
        if (attackers.isEmpty()) return@mapNotNull null
        val defenders = p.attackers(s, c)
        val cheapest = attackers.minOf { Pos.value(p.at(it)).let { v -> if (v == 0) 100 else v } }
        if (defenders.isEmpty() || cheapest < Pos.value(pc)) Hit(s, pc) else null
    }

    /** Enemy pieces attacked by the piece on [from] that it could profitably take (or the king). */
    fun targetsOf(p: Pos, from: Int): List<Hit> {
        val me = p.colorAt(from) ?: return emptyList()
        val myValue = Pos.value(p.at(from)).let { if (it == 0) 100 else it }
        return p.attacks(from).mapNotNull { t ->
            if (p.colorAt(t) != me.opposite()) return@mapNotNull null
            val pc = p.at(t)
            val v = Pos.value(pc)
            val undefended = p.attackers(t, me.opposite()).isEmpty()
            if (pc.lowercaseChar() == 'k' || v > myValue || (undefended && v >= 3)) Hit(t, pc) else null
        }
    }

    /** A fork: the piece on [from] hits two or more worthwhile targets at once. */
    fun fork(p: Pos, from: Int): List<Hit>? = targetsOf(p, from).takeIf { it.size >= 2 }

    data class PinInfo(val pinner: Int, val pinned: Int, val behind: Int, val skewer: Boolean)

    /** Pins and skewers created by [by]'s sliders. */
    fun pins(p: Pos, by: Color): List<PinInfo> {
        val out = ArrayList<PinInfo>()
        for (s in p.piecesOf(by)) {
            val t = p.at(s).lowercaseChar()
            val dirs = when (t) {
                'b' -> DIAG
                'r' -> ORTHO
                'q' -> DIAG + ORTHO
                else -> continue
            }
            for ((df, dr) in dirs) {
                var f = Pos.file(s) + df; var r = Pos.rank(s) + dr
                var first: Int? = null
                while (f in 0..7 && r in 1..8) {
                    val q = Pos.sq(f, r)
                    if (!p.isEmpty(q)) {
                        if (p.colorAt(q) != by.opposite()) break
                        if (first == null) first = q
                        else {
                            val a = p.at(first); val b = p.at(q)
                            val va = Pos.value(a).let { if (a.lowercaseChar() == 'k') 100 else it }
                            val vb = Pos.value(b).let { if (b.lowercaseChar() == 'k') 100 else it }
                            if (vb > va) out += PinInfo(s, first, q, skewer = false)
                            else if (va > vb && vb >= 3) out += PinInfo(s, first, q, skewer = true)
                            break
                        }
                    }
                    f += df; r += dr
                }
            }
        }
        return out
    }

    /** Sliders of the mover that gained an attack on a king/queen/rook because a piece moved out of the way. */
    fun discovered(before: Pos, after: Pos, movedTo: Int, mover: Color): List<Hit> {
        val out = ArrayList<Hit>()
        for (s in after.piecesOf(mover)) {
            if (s == movedTo || after.at(s).lowercaseChar() !in "brq") continue
            val was = before.attacks(s).toSet()
            for (t in after.attacks(s)) {
                if (t in was || after.colorAt(t) != mover.opposite()) continue
                if (after.at(t).lowercaseChar() in "kqr") out += Hit(t, after.at(t))
            }
        }
        return out
    }

    /** King on its back rank with no flight squares off it and an enemy rook/queen on the board. */
    fun backRankWeak(p: Pos, c: Color): Boolean {
        val k = p.kingSq(c)
        if (k < 0 || Features.relRank(k, c) != 1) return false
        if (p.count(c.opposite(), 'r') + p.count(c.opposite(), 'q') == 0) return false
        val fwd = if (c == Color.WHITE) 1 else -1
        val kf = Pos.file(k)
        val flights = (kf - 1..kf + 1).filter { it in 0..7 }.map { Pos.sq(it, Pos.rank(k) + fwd) }
        return flights.all { p.colorAt(it) == c || p.attackers(it, c.opposite()).isNotEmpty() }
    }

    /**
     * Plays up to [maxPlies] of a line and measures the material balance for [perspective].
     * Stops at the first move that does not fit the board. The balance is read at the last quiet
     * point so a line cut off mid-exchange does not count a pending recapture as a win.
     */
    fun outcome(start: Pos, line: List<String>, perspective: Color, maxPlies: Int = 10): LineOutcome {
        fun bal(p: Pos) = p.material(perspective) - p.material(perspective.opposite())
        val base = bal(start)
        var cur = start
        val positions = arrayListOf(start)
        val captures = ArrayList<Boolean>()
        for (u in line.take(maxPlies)) {
            val to = runCatching { Pos.index(u.substring(2, 4)) }.getOrNull() ?: break
            val capture = !cur.isEmpty(to) || (cur.at(runCatching { Pos.index(u.substring(0, 2)) }.getOrDefault(0)).lowercaseChar() == 'p' && u[0] != u[2])
            val next = cur.play(u) ?: break
            captures += capture
            positions += next
            cur = next
        }
        // If we cut the engine's line short in the middle of an exchange, drop the final unanswered
        // capture: the engine's continuation would very likely recapture.
        var idx = positions.size - 1
        val truncated = line.size > captures.size
        if (truncated) {
            var k = 0
            while (k < captures.size && captures[captures.size - 1 - k]) k++
            if (k % 2 == 1) idx -= 1
        }
        val endPos = positions[idx.coerceIn(0, positions.size - 1)]
        val lostMine = diffPieces(start, endPos, perspective)
        val lostTheirs = diffPieces(start, endPos, perspective.opposite())
        return LineOutcome(bal(endPos) - base, lostMine, lostTheirs, idx, endPos)
    }

    /** Pieces of [c] present in [a] but gone in [b] (promotions can make this approximate). */
    private fun diffPieces(a: Pos, b: Pos, c: Color): List<Char> {
        val out = ArrayList<Char>()
        for (t in "qrbnp") {
            val d = a.count(c, t) - b.count(c, t)
            repeat(d.coerceAtLeast(0)) { out += t }
        }
        return out
    }

    private val DIAG = listOf(1 to 1, 1 to -1, -1 to 1, -1 to -1)
    private val ORTHO = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
}
