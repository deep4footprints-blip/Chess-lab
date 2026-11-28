package app.chesslab.insight

import app.chesslab.domain.Color
import kotlin.math.abs
import kotlin.math.max

/** How good one piece is right now, with the reason in words. */
data class PieceNote(val square: Int, val piece: Char, val score: Double, val good: String?, val bad: String?)

/**
 * Strategic explanations: pawn structure, piece quality, plans, and *why* one line is better
 * than another. Heuristic and explanatory; the engine's numbers stay the judge.
 */
object Strategy {
    private fun who(c: Color) = if (c == Color.WHITE) "White" else "Black"
    private fun rr(i: Int, c: Color) = Features.relRank(i, c)
    private fun fileName(f: Int) = "${'a' + f}"
    private fun sq(i: Int) = Pos.name(i)
    private fun pawnChar(c: Color) = if (c == Color.WHITE) 'P' else 'p'

    fun pawns(p: Pos, c: Color): List<Int> = (0 until 64).filter { p.at(it) == pawnChar(c) }

    /** Pawns that cannot be supported by neighbours and whose advance square is hit by an enemy pawn. */
    fun backward(p: Pos, c: Color): List<Int> {
        val mine = pawns(p, c)
        return mine.filter { s ->
            val f = Pos.file(s); val r = rr(s, c)
            val neighbours = mine.filter { abs(Pos.file(it) - f) == 1 }
            if (neighbours.isEmpty() || neighbours.any { rr(it, c) <= r }) return@filter false
            val stopRank = Pos.rank(s) + if (c == Color.WHITE) 1 else -1
            if (stopRank !in 1..8) return@filter false
            val stop = Pos.sq(f, stopRank)
            p.attackers(stop, c.opposite()).any { p.at(it) == pawnChar(c.opposite()) }
        }
    }

    /** Squares in [c]'s half that no pawn of [c] can ever defend again (classic "holes"). */
    fun holes(p: Pos, c: Color): List<Int> {
        val mine = pawns(p, c)
        val out = ArrayList<Int>()
        for (f in 1..6) for (rank in 1..8) {
            val s = Pos.sq(f, rank)
            val r = rr(s, c)
            if (r !in 3..4 || p.at(s) == pawnChar(c)) continue
            val guardable = mine.any { abs(Pos.file(it) - f) == 1 && rr(it, c) < r }
            if (!guardable) out += s
        }
        return out
    }

    fun weaknessCount(p: Pos, c: Color, f: SideFeatures): Int = f.isolated.size + f.doubled + backward(p, c).size

    /** Pawn-structure notes for [c], each saying why it matters. */
    fun structure(p: Pos, c: Color, f: PositionFeatures): List<String> {
        val me = f.of(c); val them = f.of(c.opposite())
        val name = who(c)
        val out = ArrayList<String>()
        val endgame = !f.queensOn && me.minors + me.rooks + them.minors + them.rooks <= 4
        for (s in me.passed.sortedByDescending { rr(it, c) }.take(2)) {
            val r = rr(s, c)
            out += when {
                r >= 6 -> "$name's passed pawn on ${sq(s)} is very dangerous – only ${8 - r} step${if (8 - r > 1) "s" else ""} from queening; the opponent must spend a piece to stop it."
                endgame -> "$name has a passed pawn on ${sq(s)}: no enemy pawn can stop it, so in this endgame it is a major trump."
                else -> "$name has a passed pawn on ${sq(s)} – a long-term asset that ties enemy pieces to blockading it."
            }
        }
        val iqp = me.isolated.firstOrNull { Pos.file(it) == 3 }
        if (iqp != null) out += if (f.queensOn && !endgame) "$name has an isolated queen's pawn on ${sq(iqp)}: it gives open lines and active pieces now, but it can't be defended by pawns and becomes a target as pieces get traded."
            else "$name's isolated d-pawn on ${sq(iqp)} is a real weakness now that pieces have been traded – it can only be defended by pieces."
        me.isolated.filter { it != iqp }.take(2).forEach { out += "$name's pawn on ${sq(it)} is isolated – no neighbouring pawn can ever defend it, so pieces must do the job." }
        if (me.doubled > 0) {
            val f2 = (0..7).firstOrNull { file -> pawns(p, c).count { Pos.file(it) == file } >= 2 }
            out += "$name has doubled pawns${f2?.let { " on the ${fileName(it)}-file" } ?: ""} – they can't protect each other and make it hard to create a passed pawn."
        }
        backward(p, c).take(1).forEach { out += "$name's pawn on ${sq(it)} is backward: it can't advance safely and its neighbours are already past it – a typical target on a half-open file." }
        val mine = pawns(p, c)
        val c4 = mine.firstOrNull { Pos.file(it) == 2 && rr(it, c) == 4 }
        val d4 = mine.firstOrNull { Pos.file(it) == 3 && rr(it, c) == 4 }
        if (c4 != null && d4 != null && mine.none { Pos.file(it) == 1 || Pos.file(it) == 4 }) {
            out += "$name has hanging pawns on ${sq(c4)} and ${sq(d4)}: strong while side by side, weak once one is forced to advance."
        }
        if (me.islands >= 3) out += "$name's pawns are split into ${me.islands} islands – more islands means more targets to defend."
        // Majorities
        val theirs = pawns(p, c.opposite())
        val qMine = mine.count { Pos.file(it) <= 2 }; val qTheirs = theirs.count { Pos.file(it) <= 2 }
        val kMine = mine.count { Pos.file(it) >= 5 }; val kTheirs = theirs.count { Pos.file(it) >= 5 }
        if (mine.size + theirs.size <= 12) {
            if (qMine > qTheirs && qMine >= 2) out += "$name has a queenside pawn majority ($qMine vs $qTheirs) – advancing it can create a passed pawn."
            if (kMine > kTheirs && kMine >= 2) out += "$name has a kingside pawn majority ($kMine vs $kTheirs) – advancing it can create a passed pawn."
        }
        // Holes that the opponent can actually use.
        if (!endgame) {
            val enemyMinors = p.piecesOf(c.opposite()).filter { p.at(it).lowercaseChar() in "nb" }
            val used = holes(p, c).filter { h ->
                Pos.file(h) in 2..5 && (p.colorAt(h) == c.opposite() || enemyMinors.any { h in p.attacks(it) })
            }
            used.take(1).forEach { out += "${sq(it)} is a weak square in $name's camp – no $name pawn can ever control it, so an enemy piece can settle there." }
        }
        return out
    }

    private fun sameColourPawns(p: Pos, c: Color, bishopSq: Int): Int {
        val light = (Pos.file(bishopSq) + Pos.rank(bishopSq)) % 2 == 1
        return pawns(p, c).count { ((Pos.file(it) + Pos.rank(it)) % 2 == 1) == light }
    }

    /** Rates every piece of [c] (king only in endgames). */
    fun pieces(p: Pos, c: Color, endgame: Boolean): List<PieceNote> {
        val enemy = c.opposite()
        val enemyPassed = Features.passedPawns(p, enemy)
        val myPassed = Features.passedPawns(p, c)
        val out = ArrayList<PieceNote>()
        for (s in p.piecesOf(c)) {
            val pc = p.at(s)
            val t = pc.lowercaseChar()
            if (t == 'p' || (t == 'k' && !endgame)) continue
            val mob = p.attacks(s).count { p.colorAt(it) != c }
            val maxMob = when (t) { 'n' -> 8.0; 'b' -> 13.0; 'r' -> 14.0; 'q' -> 27.0; else -> 8.0 }
            var score = mob / maxMob * 60
            val goods = ArrayList<Pair<Double, String>>()
            val bads = ArrayList<Pair<Double, String>>()
            val f = Pos.file(s); val r = rr(s, c)
            when (t) {
                'n' -> {
                    if (f == 0 || f == 7) bads += 15.0 to "stuck on the edge of the board, where a knight controls few squares"
                    if (f in 2..5 && r in 3..6) goods += 10.0 to "well centralised"
                    if (s in Features.of(p).of(c).outposts) goods += 25.0 to "on a secure outpost that enemy pawns can't attack"
                }
                'b' -> {
                    val same = sameColourPawns(p, c, s)
                    if (same >= 4) bads += 15.0 to "hemmed in by $same of its own pawns on its colour – a 'bad' bishop"
                    if (mob >= 9) goods += 10.0 to "sweeping long diagonals"
                }
                'r' -> {
                    val filePawns = (1..8).map { p.at(Pos.sq(f, it)) }
                    when {
                        filePawns.none { it.lowercaseChar() == 'p' } -> goods += 15.0 to "on the open ${fileName(f)}-file"
                        filePawns.none { it == pawnChar(c) } -> goods += 8.0 to "on the half-open ${fileName(f)}-file"
                    }
                    if (r == 7) goods += 20.0 to "on the 7th rank, attacking pawns from behind"
                    if (myPassed.any { Pos.file(it) == f && rr(it, c) > r }) goods += 15.0 to "behind its own passed pawn, pushing it forward"
                    if (enemyPassed.any { Pos.file(it) == f && rr(it, c) < r }) goods += 10.0 to "behind the enemy passed pawn, stopping it from the rear"
                    if (mob <= 3) bads += 10.0 to "passive, with hardly any moves"
                }
                'k' -> {
                    val dist = max(abs(f * 2 - 7), abs(Pos.rank(s) * 2 - 9)) / 2
                    score = (4 - dist) * 15.0
                    if (dist <= 1) goods += 15.0 to "active in the centre – in endgames the king is a fighting piece"
                    if (dist >= 3) bads += 15.0 to "far from the action"
                }
            }
            val front = enemyPassed.any { ep -> Pos.file(ep) == f && rr(ep, enemy) + 1 == rr(s, enemy) }
            if (front) goods += 15.0 to "blockading the enemy passed pawn"
            if (p.attackers(s, enemy).isNotEmpty() && p.attackers(s, c).isEmpty() && t != 'k') bads += 20.0 to "loose – attacked and not defended"
            if (mob <= 2 && t != 'k') bads += 10.0 to "nearly immobile"
            score += goods.sumOf { it.first } - bads.sumOf { it.first }
            out += PieceNote(s, pc, score, goods.maxByOrNull { it.first }?.second, bads.maxByOrNull { it.first }?.second)
        }
        return out.sortedByDescending { it.score }
    }

    /** "White's best piece: …; worst piece: …" lines. */
    fun pieceLines(p: Pos, f: PositionFeatures): List<String> {
        val endgame = !f.queensOn && f.white.minors + f.white.rooks + f.black.minors + f.black.rooks <= 4
        val out = ArrayList<String>()
        for (c in listOf(Color.WHITE, Color.BLACK)) {
            val ps = pieces(p, c, endgame)
            if (ps.isEmpty()) continue
            val best = ps.first()
            val worst = ps.last().takeIf { ps.size > 1 && it.bad != null }
            val b = "${who(c)}'s best piece is the ${Pos.pieceName(best.piece)} on ${sq(best.square)}${best.good?.let { " – $it" } ?: ""}."
            val w = worst?.let { " Worst: the ${Pos.pieceName(it.piece)} on ${sq(it.square)}, ${it.bad} – improving it is a natural plan." } ?: ""
            out += b + w
        }
        return out
    }

    /** Concrete plans for [c], each with the reason. */
    fun plans(p: Pos, f: PositionFeatures, c: Color, esWhite: Double?): List<String> {
        val enemy = c.opposite()
        val me = f.of(c); val them = f.of(enemy)
        val name = who(c)
        val out = ArrayList<String>()
        val endgame = !f.queensOn && me.minors + me.rooks + them.minors + them.rooks <= 4
        val myEs = esWhite?.let { if (c == Color.WHITE) it else 1 - it }
        val matDiff = me.material - them.material

        if (myEs != null && myEs >= 0.85 && matDiff >= 2) out += "$name: trade pieces (not pawns) – every trade makes the extra material count for more and removes counterplay."
        if (myEs != null && myEs <= 0.2 && matDiff <= -2) out += "$name: avoid trades and look for activity or tricks – simplification only helps the side with more material."
        them.passed.maxByOrNull { rr(it, enemy) }?.let { ep ->
            if (rr(ep, enemy) >= 4 || endgame) out += "$name: stop the passed pawn on ${sq(ep)} – put a piece (ideally a knight or the king) on the square in front of it."
        }
        me.passed.maxByOrNull { rr(it, c) }?.let { mp ->
            out += if (endgame) "$name: push the passed pawn on ${sq(mp)}, escorted by the king or a rook behind it."
            else "$name: support the passed pawn on ${sq(mp)} and push it when the pieces are ready."
        }
        if (endgame) {
            val k = p.kingSq(c)
            if (k >= 0) {
                val dist = max(abs(Pos.file(k) * 2 - 7), abs(Pos.rank(k) * 2 - 9)) / 2
                if (dist >= 2) out += "$name: centralise the king – with few pieces left it is a strong attacker and defender."
            }
        }
        val targets = them.isolated + backward(p, enemy)
        if (targets.isNotEmpty() && !endgame) out += "$name: pile up on the weak pawn on ${sq(targets.first())} – it can only be defended by pieces."
        else if (targets.isNotEmpty()) out += "$name: go after the weak pawn on ${sq(targets.first())} with the king."
        if (f.queensOn && them.kingSafety < 45 && me.mobility >= them.mobility) out += "$name: the enemy king is short of cover – bring more pieces toward it before opening lines."
        val holes = holes(p, enemy).filter { Pos.file(it) in 2..5 && p.isEmpty(it) }
        if (holes.isNotEmpty() && p.count(c, 'n') > 0 && !endgame) out += "$name: a knight would be superb on ${sq(holes.first())} – no enemy pawn can ever drive it away."
        val worst = pieces(p, c, endgame).lastOrNull()?.takeIf { it.bad != null }
        if (worst != null) out += "$name: improve the ${Pos.pieceName(worst.piece)} on ${sq(worst.square)} (${worst.bad})."
        if (me.rooks > 0 && me.rooksOnOpenFiles == 0) {
            (0..7).firstOrNull { file -> (1..8).none { r -> p.at(Pos.sq(file, r)).lowercaseChar() == 'p' } }?.let {
                out += "$name: occupy the open ${fileName(it)}-file with a rook – open files are highways into the enemy camp."
            }
        }
        return out.distinct().take(3)
    }

    private fun bal(p: Pos, c: Color) = p.material(c) - p.material(c.opposite())
    private fun kingCentreDist(p: Pos, c: Color): Int {
        val k = p.kingSq(c); if (k < 0) return 4
        return max(abs(Pos.file(k) * 2 - 7), abs(Pos.rank(k) * 2 - 9)) / 2
    }

    /**
     * Reasons why the position at the end of line [a] is better for [m] than at the end of line [b],
     * most important first. Each reason is a clause that can follow "because".
     */
    fun contrast(m: Color, a: Pos, b: Pos): List<String> {
        val o = m.opposite()
        val fa = Features.of(a); val fb = Features.of(b)
        val r = ArrayList<Pair<Double, String>>()
        val mat = bal(a, m) - bal(b, m)
        if (mat >= 1) r += 10.0 * mat to "${who(m)} keeps ${Commentary.materialWords(mat)} more on the board"
        val passA = fa.of(m).passed.map { Pos.file(it) }.toSet(); val passB = fb.of(m).passed.map { Pos.file(it) }.toSet()
        (passA - passB).firstOrNull()?.let { r += 7.0 to "${who(m)} gets a passed pawn on the ${fileName(it)}-file" }
        val oppAdvA = fa.of(o).passed.maxOfOrNull { rr(it, o) } ?: 0
        val oppAdvB = fb.of(o).passed.maxOfOrNull { rr(it, o) } ?: 0
        if (oppAdvB - oppAdvA >= 1 && oppAdvB >= 4) r += 6.0 + oppAdvB to "${who(o)}'s passed pawn stays under control"
        val queens = fa.queensOn || fb.queensOn
        if (queens) {
            val ks = fa.of(m).kingSafety - fb.of(m).kingSafety
            if (ks >= 15) r += ks / 4.0 to "${who(m)}'s king stays safer"
            val ko = fb.of(o).kingSafety - fa.of(o).kingSafety
            if (ko >= 15) r += ko / 4.0 to "${who(o)}'s king ends up more exposed"
        }
        val mobM = fa.of(m).mobility - fb.of(m).mobility
        if (mobM >= 4 && mobM >= fb.of(m).mobility * 0.2) r += mobM / 2.0 to "${who(m)}'s pieces get more room to work"
        val mobO = fb.of(o).mobility - fa.of(o).mobility
        if (mobO >= 4 && mobO >= fb.of(o).mobility * 0.2) r += mobO / 2.5 to "${who(o)}'s pieces are pushed into passivity"
        val wo = weaknessCount(a, o, fa.of(o)) - weaknessCount(b, o, fb.of(o))
        if (wo >= 1) {
            val newWeak = (fa.of(o).isolated + backward(a, o)).firstOrNull { it !in fb.of(o).isolated }
            r += 4.0 * wo to "${who(o)} is left with ${newWeak?.let { "a weak pawn on ${sq(it)}" } ?: "weaker pawns"}"
        }
        val wm = weaknessCount(b, m, fb.of(m)) - weaknessCount(a, m, fa.of(m))
        if (wm >= 1) r += 3.0 * wm to "${who(m)}'s pawn structure stays healthier"
        val endgame = !fa.queensOn && fa.of(m).minors + fa.of(m).rooks + fa.of(o).minors + fa.of(o).rooks <= 4
        if (endgame && kingCentreDist(b, m) - kingCentreDist(a, m) >= 1) r += 3.0 to "${who(m)}'s king gets more active"
        if (queens.not() && endgame && kingCentreDist(a, o) - kingCentreDist(b, o) >= 1) r += 2.5 to "${who(o)}'s king is kept away from the centre"
        return r.sortedByDescending { it.first }.map { it.second }.distinct().take(3)
    }

    fun joinReasons(rs: List<String>): String = when (rs.size) {
        0 -> ""
        1 -> rs[0]
        2 -> "${rs[0]} and ${rs[1]}"
        else -> rs.dropLast(1).joinToString(", ") + " and " + rs.last()
    }
}
