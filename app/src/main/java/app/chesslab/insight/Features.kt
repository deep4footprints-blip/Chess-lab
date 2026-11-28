package app.chesslab.insight

import app.chesslab.domain.Color

/** Human-readable positional features for one side. Heuristic, explanatory – not an evaluation. */
data class SideFeatures(
    val material: Int,
    val pawns: Int,
    val minors: Int,
    val rooks: Int,
    val queens: Int,
    val mobility: Int,
    /** 0 (exposed) … 100 (very safe). */
    val kingSafety: Int,
    val kingZoneAttacks: Int,
    val shieldPawns: Int,
    val castled: Boolean,
    val isolated: List<Int>,
    val doubled: Int,
    val passed: List<Int>,
    val islands: Int,
    val center: Int,
    val space: Int,
    val bishopPair: Boolean,
    val rooksOnOpenFiles: Int,
    val rookOnSeventh: Boolean,
    val outposts: List<Int>,
    val undeveloped: Int,
)

data class PositionFeatures(val white: SideFeatures, val black: SideFeatures, val queensOn: Boolean) {
    fun of(c: Color) = if (c == Color.WHITE) white else black
}

object Features {
    private val CENTER = listOf("d4", "e4", "d5", "e5").map { Pos.index(it) }

    /** Rank counted from [c]'s side (1 = own back rank). */
    fun relRank(i: Int, c: Color) = if (c == Color.WHITE) Pos.rank(i) else 9 - Pos.rank(i)

    private fun pawnFiles(p: Pos, c: Color): List<List<Int>> {
        val pawn = if (c == Color.WHITE) 'P' else 'p'
        return (0..7).map { f -> (1..8).map { r -> Pos.sq(f, r) }.filter { p.at(it) == pawn } }
    }

    fun passedPawns(p: Pos, c: Color): List<Int> {
        val enemy = pawnFiles(p, c.opposite())
        return pawnFiles(p, c).flatten().filter { s ->
            val f = Pos.file(s); val rr = relRank(s, c)
            (maxOf(0, f - 1)..minOf(7, f + 1)).none { ef -> enemy[ef].any { relRank(it, c) > rr } }
        }
    }

    fun of(p: Pos): PositionFeatures {
        val queensOn = p.count(Color.WHITE, 'q') + p.count(Color.BLACK, 'q') > 0
        return PositionFeatures(side(p, Color.WHITE), side(p, Color.BLACK), queensOn)
    }

    private fun side(p: Pos, c: Color): SideFeatures {
        val enemy = c.opposite()
        val files = pawnFiles(p, c)
        val enemyFiles = pawnFiles(p, enemy)
        val pawnSquares = files.flatten()
        val isolated = pawnSquares.filter { s -> val f = Pos.file(s); (f - 1 < 0 || files[f - 1].isEmpty()) && (f + 1 > 7 || files[f + 1].isEmpty()) }
        val doubled = files.sumOf { (it.size - 1).coerceAtLeast(0) }
        var islands = 0
        var inIsland = false
        for (f in 0..7) { if (files[f].isNotEmpty()) { if (!inIsland) islands++; inIsland = true } else inIsland = false }

        // King safety
        val k = p.kingSq(c)
        var zoneAttacks = 0
        var shield = 0
        var openNear = 0
        var shieldSlots = 0
        if (k >= 0) {
            val kf = Pos.file(k); val kr = Pos.rank(k)
            for (df in -1..1) for (dr in -1..1) {
                val f = kf + df; val r = kr + dr
                if (f in 0..7 && r in 1..8) zoneAttacks += p.attackers(Pos.sq(f, r), enemy).size
            }
            val fwd = if (c == Color.WHITE) 1 else -1
            for (df in -1..1) {
                val f = kf + df
                if (f !in 0..7) continue
                shieldSlots++
                val hasShield = listOf(kr + fwd, kr + 2 * fwd).any { r -> r in 1..8 && files[f].contains(Pos.sq(f, r)) }
                if (hasShield) shield++
                if (files[f].isEmpty()) openNear++
            }
        }
        val castled = p.hasCastled(c)
        val enemyQueen = p.count(enemy, 'q') > 0
        val kingCentral = k >= 0 && Pos.file(k) in 3..5 && relRank(k, c) <= 2
        var safety = 100 - zoneAttacks * 9 - (shieldSlots - shield) * 10 - openNear * 8
        if (kingCentral && !castled && !p.canStillCastle(c) && enemyQueen) safety -= 15
        if (k >= 0 && relRank(k, c) >= 3 && enemyQueen) safety -= 15
        if (!enemyQueen) safety = (safety + 100) / 2
        safety = safety.coerceIn(0, 100)

        val center = CENTER.sumOf { s ->
            p.attackers(s, c).size + when {
                p.at(s) == (if (c == Color.WHITE) 'P' else 'p') -> 2
                p.colorAt(s) == c -> 1
                else -> 0
            }
        }
        val attacked = HashSet<Int>()
        for (s in p.piecesOf(c)) for (t in p.attacks(s)) if (relRank(t, c) >= 5) attacked += t
        val space = attacked.size

        val rookChar = if (c == Color.WHITE) 'R' else 'r'
        val rooks = (0 until 64).filter { p.at(it) == rookChar }
        val rooksOpen = rooks.count { files[Pos.file(it)].isEmpty() }
        val rookSeventh = rooks.any { relRank(it, c) == 7 }

        val knight = if (c == Color.WHITE) 'N' else 'n'
        val bishop = if (c == Color.WHITE) 'B' else 'b'
        val outposts = (0 until 64).filter { (p.at(it) == knight || p.at(it) == bishop) && relRank(it, c) in 4..6 }.filter { s ->
            val f = Pos.file(s); val rr = relRank(s, c)
            val defendedByPawn = p.attackers(s, c).any { p.at(it).lowercaseChar() == 'p' }
            val canBeHit = listOf(f - 1, f + 1).filter { it in 0..7 }.any { ef -> enemyFiles[ef].any { relRank(it, c) > rr } }
            defendedByPawn && !canBeHit
        }
        val home = if (c == Color.WHITE) listOf("b1", "g1", "c1", "f1") else listOf("b8", "g8", "c8", "f8")
        val undeveloped = home.map { Pos.index(it) }.count { s -> p.at(s) == knight || p.at(s) == bishop }

        return SideFeatures(
            material = p.material(c), pawns = p.count(c, 'p'), minors = p.count(c, 'n') + p.count(c, 'b'),
            rooks = p.count(c, 'r'), queens = p.count(c, 'q'), mobility = p.mobility(c),
            kingSafety = safety, kingZoneAttacks = zoneAttacks, shieldPawns = shield, castled = castled,
            isolated = isolated, doubled = doubled, passed = passedPawns(p, c), islands = islands,
            center = center, space = space, bishopPair = p.count(c, 'b') >= 2,
            rooksOnOpenFiles = rooksOpen, rookOnSeventh = rookSeventh, outposts = outposts, undeveloped = undeveloped,
        )
    }
}
