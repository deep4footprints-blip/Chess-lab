package app.chesslab.insight

import app.chesslab.domain.Color
import app.chesslab.domain.GamePhase

/** A named pawn structure (after Soltis / Flores Rios) with the standard plans for each side. */
data class NamedStructure(
    val name: String,
    val summary: String,
    val whitePlan: String,
    val blackPlan: String,
    /** Thematic pawn breaks / key moves as destination squares, per side. */
    val whiteKeys: Set<String>,
    val blackKeys: Set<String>,
) {
    fun planFor(c: Color) = if (c == Color.WHITE) whitePlan else blackPlan
    fun keysFor(c: Color) = if (c == Color.WHITE) whiteKeys else blackKeys
}

/** Opening explorer data for one position (Lichess masters database). */
data class BookMove(val uci: String, val san: String, val games: Long)
data class BookInfo(val totalGames: Long, val moves: List<BookMove>, val openingName: String?, val playedUci: String) {
    val played: BookMove? get() = moves.firstOrNull { it.uci == playedUci }
    val share: Double get() = if (totalGames <= 0) 0.0 else (played?.games ?: 0).toDouble() / totalGames
    val inBook: Boolean get() = (played?.games ?: 0) >= 5
    val mainMove: BookMove? get() = moves.maxByOrNull { it.games }
}

object Principles {
    private fun pawnAt(p: Pos, c: Color, sq: String) = p.at(Pos.index(sq)) == (if (c == Color.WHITE) 'P' else 'p')
    private fun pawnOnFile(p: Pos, c: Color, file: Char) = (1..8).any { r -> pawnAt(p, c, "$file$r") }

    /** Recognises the main named structures from the central pawns. */
    fun structure(p: Pos): NamedStructure? {
        val W = Color.WHITE; val B = Color.BLACK
        fun w(s: String) = pawnAt(p, W, s)
        fun b(s: String) = pawnAt(p, B, s)
        fun wf(f: Char) = pawnOnFile(p, W, f)
        fun bf(f: Char) = pawnOnFile(p, B, f)
        return when {
            w("d4") && w("e5") && b("d5") && b("e6") -> NamedStructure(
                "French pawn chain",
                "White's chain d4–e5 points at the kingside; Black's chain d5–e6 points at the queenside.",
                "gain space and attack on the kingside (f4–f5, pieces toward Black's king), and defend the base of the chain on d4",
                "undermine White's chain: ...c5 hits the base d4, ...f6 hits the head e5",
                setOf("f4", "f5", "g4"), setOf("c5", "f6"),
            )
            w("d5") && w("e4") && b("d6") && b("e5") -> NamedStructure(
                "King's Indian pawn chain",
                "The centre is locked: White's chain points at the queenside, Black's at the kingside.",
                "attack on the queenside with c4–c5 (and b4), opening the c-file against d6",
                "attack the king with ...f5, ...f4 and ...g5 – a kingside pawn storm",
                setOf("c5", "b4", "b5"), setOf("f5", "f4", "g5", "g4"),
            )
            w("d5") && w("e4") && b("c5") && b("d6") && !bf('e') -> NamedStructure(
                "Benoni structure",
                "White has a central space advantage; Black has a queenside majority and the long dark diagonal.",
                "prepare the e4–e5 break (often with f4) to open the centre",
                "expand on the queenside with ...a6 and ...b5, and keep pressure on e4",
                setOf("e5", "f4"), setOf("b5", "a6", "f5"),
            )
            w("d4") && !wf('c') && !wf('e') && !bf('d') -> NamedStructure(
                "Isolated queen's pawn (White)",
                "White's d4 pawn has no neighbours: it gives White space and open lines, but it can become a target.",
                "use the active pieces for a kingside attack, plant a knight on e5, and look for the d4–d5 break",
                "blockade the square in front (d5), trade pieces, and target d4 in the endgame",
                setOf("d5", "Ne5"), setOf("Nd5"),
            )
            b("d5") && !bf('c') && !bf('e') && !wf('d') -> NamedStructure(
                "Isolated queen's pawn (Black)",
                "Black's d5 pawn has no neighbours: active play for Black now, a weakness later.",
                "blockade d4, trade pieces, and pile up on d5",
                "use the active pieces, put a knight on e4, and look for ...d4",
                setOf("Nd4"), setOf("d4", "Ne4"),
            )
            w("d4") && !wf('c') && wf('e') && b("d5") && b("c6") && !bf('e') -> NamedStructure(
                "Carlsbad structure",
                "The classic Exchange Queen's Gambit structure: White has the half-open c-file, Black the half-open e-file.",
                "the minority attack – push b4–b5 to create a weak pawn on c6 – or play in the centre with f3 and e4",
                "play on the kingside with ...Ne4 and ...f5, or meet b5 with ...c5",
                setOf("b4", "b5", "e4", "f3"), setOf("Ne4", "f5", "c5"),
            )
            w("c4") && w("e4") && !wf('d') && !bf('c') && (b("d6") || b("d7")) && (b("a6") && b("b6") && b("e6")) -> NamedStructure(
                "Hedgehog",
                "Black's pawns sit compactly on the 6th rank – solid but cramped, waiting to spring.",
                "keep the bind, restrict ...b5 and ...d5, and slowly build pressure",
                "wait, regroup, and strike with ...b5 or ...d5 at the right moment",
                setOf("e5", "c5", "f4", "g4"), setOf("b5", "d5"),
            )
            w("c4") && w("e4") && !wf('d') && !bf('c') && (b("d6") || b("d7")) -> NamedStructure(
                "Maroczy bind",
                "White's pawns on c4 and e4 clamp down on d5 and restrict Black.",
                "keep the bind, use the d5 square, and avoid allowing ...b5 or ...d5",
                "free the position with ...b5 or ...d5, pressure c4 and use the dark squares",
                setOf("Nd5"), setOf("b5", "d5", "f5"),
            )
            w("e4") && !wf('d') && !bf('c') && wf('c') && (b("d6") || b("d7")) && (bf('e')) -> NamedStructure(
                "Open Sicilian",
                "Black has a central pawn majority and the half-open c-file; White has more space and quick development.",
                "attack on the kingside (f4, g4–g5) and use the d5 square",
                "counterattack on the queenside (...b5, ...Rc8 on the half-open c-file) and aim for ...d5",
                setOf("f4", "f5", "g4", "g5", "e5", "Nd5"), setOf("b5", "b4", "d5"),
            )
            (w("c3") && w("d4") && w("e3") && w("f4")) -> NamedStructure(
                "Stonewall (White)",
                "White's pawns on c3–d4–e3–f4 form a wall: e5 is a superb outpost, but e4 is a hole and the c1-bishop is hemmed in.",
                "put a knight on e5 and attack on the kingside",
                "occupy e4 and trade off White's good pieces",
                setOf("Ne5", "g4"), setOf("Ne4"),
            )
            (b("c6") && b("d5") && b("e6") && b("f5")) -> NamedStructure(
                "Stonewall (Black)",
                "Black's pawns on c6–d5–e6–f5 form a wall: e4 is a strong outpost for Black, but e5 is a hole.",
                "occupy e5 with a knight and trade Black's good bishop",
                "put a knight on e4 and attack on the kingside",
                setOf("Ne5"), setOf("Ne4", "g5"),
            )
            !wf('d') && !wf('e') && !bf('d') && !bf('e') -> NamedStructure(
                "Open centre",
                "No central pawns are left: piece activity, open files and king safety decide.",
                "activate the pieces, take open files and use the bishops",
                "activate the pieces, take open files and use the bishops",
                emptySet(), emptySet(),
            )
            w("d4") && b("d5") && w("e4").not() && w("e3") && (b("e6") || b("c6")) -> NamedStructure(
                "Queen's Gambit structure",
                "A solid d4/d5 centre: the fight is about the c- and e-pawn breaks.",
                "prepare c4 or e4 to challenge d5 and gain space",
                "challenge the centre with ...c5 or ...e5 to free the position",
                setOf("c4", "e4"), setOf("c5", "e5"),
            )
            else -> null
        }
    }

    /** Picks one of several phrasings deterministically, so the text doesn't repeat word for word. */
    fun pick(seed: Int, vararg options: String): String = options[Math.floorMod(seed, options.size)]

    data class Context(
        val ply: Int,
        val mover: Color,
        val phase: GamePhase,
        val before: Pos,
        val after: Pos,
        val uci: String,
        val san: String,
        val fb: PositionFeatures,
        val fa: PositionFeatures,
        val esWhite: Double?,
        val error: Boolean,
        val movedBefore: Boolean,
        val recapture: Boolean = false,
        /** Best/excellent moves are never criticised by a rule of thumb. */
        val good: Boolean = false,
    )

    data class Principle(val id: String, val text: String)

    /** One principle that applies to this move, phrased like an annotator would. */
    fun principleFor(c: Context): Principle? = principleText(c)?.let { (id, t) -> Principle(id, t) }

    private fun principleText(c: Context): Pair<String, String>? {
        val from = Pos.index(c.uci.substring(0, 2)); val to = Pos.index(c.uci.substring(2, 4))
        val piece = c.before.at(from)
        val type = piece.lowercaseChar()
        val m = c.mover; val o = m.opposite()
        val capture = !c.before.isEmpty(to)
        val myMat = c.fa.of(m).material - c.fa.of(o).material
        val myEs = c.esWhite?.let { if (m == Color.WHITE) it else 1 - it }
        val seed = c.ply

        if (c.san.startsWith("O-O")) return "castle" to pick(seed,
            "Castling early is one of the main goals of the opening: the king is safe and the rooks are connected.",
            "With the king tucked away, the rooks can now come to the centre files.")

        if (c.phase == GamePhase.OPENING) {
            if (!c.good && type == 'q' && !capture && c.ply <= 16 && c.fb.of(m).undeveloped >= 2 && Features.relRank(to, m) >= 4)
                return "queen-early" to "An early queen sortie: the queen can become a target, and the opponent gains time by developing with tempo."
            if (!c.good && c.movedBefore && type in "nbq" && !capture && c.fb.of(m).undeveloped >= 2 && Tactics.hanging(c.before, m).none { it.target == from })
                return "same-piece" to "Moving the same piece twice in the opening, with other pieces still undeveloped, usually costs time."
            if (!c.good && type == 'p' && Pos.file(to) in listOf(0, 7) && c.fb.of(m).undeveloped >= 3)
                return "edge-pawn" to "Edge pawn moves don't develop anything; in the opening every tempo should go into the centre or development."
            if (type in "nb" && Features.relRank(from, m) == 1 && !capture)
                return "develop" to pick(seed,
                    "Develop, then castle: every new piece in play makes the next plan easier.",
                    "Knights and bishops belong off the back rank and pointing at the centre – each developing move adds force to the fight.")
            if (type == 'p' && !capture && Pos.name(to) in setOf("d4", "e4", "d5", "e5"))
                return "centre-pawns" to "Central pawns grab space and give the pieces good squares behind them."
        }

        if (capture && !c.recapture && Pos.value(c.before.at(to)) == Pos.value(piece) && type != 'p' && myMat >= 2 && (myEs ?: 0.5) >= 0.65)
            return "trade-ahead" to "When you are ahead in material, trading pieces is the simplest way to win: every exchange makes the extra material count for more."
        if (capture && Pos.value(c.before.at(to)) == Pos.value(piece) && type != 'p' && myMat <= -2 && (myEs ?: 0.5) <= 0.35)
            return "trade-behind" to "Trading pieces when you are behind in material usually helps the opponent; the defender wants to keep pieces on."

        if (type == 'p' && capture) {
            val fromF = Pos.file(from); val toF = Pos.file(to)
            if (kotlin.math.abs(3.5 - toF) < kotlin.math.abs(3.5 - fromF)) return "capture-centre" to "Capturing toward the centre is the general rule with pawns – it strengthens central control."
        }

        if (type == 'p' && c.fb.queensOn && c.fb.of(m).kingSafety - c.fa.of(m).kingSafety >= 15)
            return "king-pawns" to "Pawn moves in front of your own king can't be taken back – each one leaves squares the enemy pieces can use."

        if (c.phase == GamePhase.ENDGAME || (!c.fa.queensOn && c.fa.of(m).minors + c.fa.of(m).rooks <= 2)) {
            if (type == 'k') return "king-active" to pick(seed,
                "In the endgame the king becomes a strong piece – it should march toward the centre and the pawns.",
                "King activity is the first rule of the endgame.")
            if (type == 'p' && from in c.fb.of(m).passed) return "push-passer" to "Passed pawns must be pushed – each step forward ties down more of the opponent's force."
            if (type == 'r' && c.fa.of(m).passed.any { Pos.file(it) == Pos.file(to) && Features.relRank(it, m) > Features.relRank(to, m) })
                return "rook-behind" to "Rooks belong behind passed pawns – from there the rook gains scope as the pawn advances (Tarrasch's rule)."
            if (type == 'n' && c.fb.of(o).passed.any { Pos.file(it) == Pos.file(to) && Features.relRank(it, o) + 1 == Features.relRank(to, o) })
                return "knight-blockade" to "The knight is the ideal blockader of a passed pawn: it keeps its activity even while standing in front of it."
        }

        if (type == 'r' && Pos.file(from) != Pos.file(to) && (1..8).none { c.after.at(Pos.sq(Pos.file(to), it)).lowercaseChar() == 'p' })
            return "rook-open" to "Rooks belong on open files – from there they can penetrate into the enemy camp."
        if (type == 'n' && to in c.fa.of(m).outposts)
            return "outpost" to "A knight on an outpost – supported by a pawn and safe from enemy pawns – is a long-term asset that is very hard to dislodge."

        if (c.error && Tactics.hanging(c.after, m).any { Pos.value(it.piece) >= 3 })
            return "loose-pieces" to "Loose pieces drop off: before each move, check every capture, check and threat your opponent will have."
        return null
    }
}
