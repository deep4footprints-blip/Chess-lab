package app.chesslab.insight

import app.chesslab.domain.Color
import app.chesslab.domain.GamePhase
import app.chesslab.domain.MoveLabel
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** One engine line. Scores are White's perspective; [mateWhite] > 0 means White mates in N. */
data class EngineLine(val pvUci: List<String>, val pvSan: List<String>, val cpWhite: Int?, val mateWhite: Int?) {
    val first: String? get() = pvUci.firstOrNull()
    val firstSan: String? get() = pvSan.firstOrNull()
    fun mateFor(c: Color): Int? = mateWhite?.let { if (c == Color.WHITE) it else -it }
}

/** Everything known about one played move, assembled from stored engine output. */
data class MoveFacts(
    val ply: Int,
    val mover: Color,
    val san: String,
    val uci: String,
    val fenBefore: String,
    val fenAfter: String,
    val phase: GamePhase,
    val label: MoveLabel?,
    val lossEs: Double?,
    val accuracy: Double?,
    /** Expected score of the position before the move (best play), White's perspective. */
    val esBeforeWhite: Double?,
    /** Expected score after the played move, White's perspective. */
    val esAfterWhite: Double?,
    /** Engine's top line in the position before the move. */
    val best: EngineLine?,
    /** Engine's top line in the position after the move (the opponent's best answer). */
    val reply: EngineLine?,
    val topTwoGap: Double?,
    val playedRank: Int?,
    val moveTimeCs: Int?,
    val clockAfterCs: Int?,
    val timeTrouble: Boolean,
    val prevUci: String?,
    /** Engine's second-best line before the move (to explain why the best move is best). */
    val second: EngineLine? = null,
    /** Master-database information for the position before the move, if fetched. */
    val book: BookInfo? = null,
)

enum class Tone { GREAT, GOOD, NEUTRAL, DUBIOUS, BAD, TERRIBLE }
enum class ArrowKind { PLAYED, BEST, THREAT }
enum class MarkKind { HANGING, TARGET, STRENGTH }

data class Arrow(val from: Int, val to: Int, val kind: ArrowKind)
data class Mark(val square: Int, val kind: MarkKind)

data class MoveComment(
    val ply: Int,
    val symbol: String,
    val headline: String,
    val tone: Tone,
    /** Key moments get a full note; routine moves a single line. */
    val isKey: Boolean,
    /** The annotator's note: intent, what is right or wrong and why, the better idea. */
    val annotation: List<String>,
    /** A chess principle the move illustrates or violates. */
    val principle: String?,
    val principleId: String? = null,
    /** Where we are in the game story (theory, trades, phase change). */
    val context: String?,
    /** What the opponent wants now. */
    val opponent: List<String>,
    val motifs: List<Motif>,
    val arrows: List<Arrow>,
    val marks: List<Mark>,
    /** Best line in SAN, starting with the best move, with move numbers. */
    val bestLine: String?,
    /** Opponent's best answer to the played move, with move numbers. */
    val replyLine: String?,
    val bestLineUci: List<String>,
    val replyLineUci: List<String>,
    /** Engine numbers, kept out of the prose. */
    val engineNote: String?,
    val moverWinBefore: Double?,
    val moverWinAfter: Double?,
    /** Evaluation in words, material, king safety, activity after the move. */
    val picture: List<String>,
    val structureName: String?,
    val structureSummary: String?,
    /** Pawn structure notes for both sides (with why they matter). */
    val structure: List<String>,
    /** Best/worst piece per side. */
    val pieces: List<String>,
    /** Plans for both sides. */
    val plans: List<String>,
    val features: PositionFeatures,
) {
    /** Flat text, kept for exports and tests. */
    val body: List<String> get() = annotation + listOfNotNull(principle, context) + opponent
}

/** Game-level state carried from move to move while annotating. */
data class AnnotationContext(
    val outOfBookPly: Int? = null,
    val previousStructure: String? = null,
    /** Squares (from-squares of moves) already used by each piece this game, to spot repeated moves. */
    val movedSquares: Set<Int> = emptySet(),
    /** Principles already explained (each is told once per side). */
    val usedPrinciples: Set<String> = emptySet(),
    val lastOpeningName: String? = null,
)

object Commentary {
    private fun who(c: Color) = if (c == Color.WHITE) "White" else "Black"
    private fun pctText(x: Double) = "${(x * 100).roundToInt()}%"
    private fun sqName(i: Int) = Pos.name(i)
    private fun pn(c: Char) = Pos.pieceName(c)

    fun moveNo(ply: Int): String = if (ply % 2 == 1) "${(ply + 1) / 2}." else "${ply / 2}…"

    /** SAN line with move numbers, starting at [startPly] (the ply number of the first move). */
    fun numbered(startPly: Int, san: List<String>, max: Int = 8): String {
        val sb = StringBuilder()
        for ((i, m) in san.take(max).withIndex()) {
            val p = startPly + i
            if (i == 0 || p % 2 == 1) sb.append(if (p % 2 == 1) "${(p + 1) / 2}. " else "${p / 2}… ")
            sb.append(m).append(' ')
        }
        return sb.toString().trim()
    }

    fun materialWords(units: Int): String = when (abs(units)) {
        0 -> "nothing"
        1 -> "a pawn"
        2 -> "two pawns"
        3 -> "a piece"
        4 -> "a piece and a pawn"
        5 -> "a rook's worth"
        in 6..8 -> "a lot of material"
        else -> "a queen's worth of material"
    }

    /** Pieces [a] lost that were not matched by an equal loss in [b] (e.g. a knight for a knight cancels out). */
    fun netLost(a: List<Char>, b: List<Char>): List<Char> {
        val rest = b.toMutableList()
        val out = ArrayList<Char>()
        for (x in a.sortedByDescending { Pos.value(it) }) {
            val i = rest.indexOfFirst { Pos.value(it) == Pos.value(x) }
            if (i >= 0) rest.removeAt(i) else out += x
        }
        return out
    }

    private fun lostText(pieces: List<Char>): String? {
        if (pieces.isEmpty()) return null
        val main = pieces.filter { it != 'p' }
        return when {
            main.isEmpty() -> if (pieces.size == 1) "a pawn" else "${pieces.size} pawns"
            main.size == 1 && pieces.size == 1 -> "the ${pn(main[0])}"
            main.size == 1 -> "the ${pn(main[0])} and ${if (pieces.size == 2) "a pawn" else "${pieces.size - 1} pawns"}"
            else -> main.groupingBy { it }.eachCount().entries.joinToString(" and ") { (k, n) -> if (n == 1) "a ${pn(k)}" else "two ${pn(k)}s" }
        }
    }

    private fun joinParts(parts: List<String>): String = when (parts.size) {
        0 -> "is played"
        1 -> parts[0]
        2 -> "${parts[0]} and ${parts[1]}"
        else -> parts.dropLast(1).joinToString(", ") + " and " + parts.last()
    }

    /**
     * What a move does, in plain words, e.g. "rescues the attacked knight and blockades the passed
     * pawn on a6". The most important effects come first; downsides are appended with "but".
     */
    fun describe(
        before: Pos, uci: String, san: String, mover: Color, phase: GamePhase, prevUci: String? = null,
        withDownsides: Boolean = true,
    ): Pair<String, List<Motif>> {
        val motifs = ArrayList<Motif>()
        if (uci.length < 4) return "is played" to motifs
        val from = Pos.index(uci.substring(0, 2)); val to = Pos.index(uci.substring(2, 4))
        val piece = before.at(from)
        val type = piece.lowercaseChar()
        val after = before.play(uci) ?: return "is played" to motifs
        val opp = mover.opposite()
        val parts = ArrayList<Pair<Int, String>>()
        val downsides = ArrayList<String>()
        val fb = Features.of(before); val fa = Features.of(after)

        if (san.startsWith("O-O")) {
            motifs += Motif.CASTLING
            parts += 50 to (if (san.startsWith("O-O-O")) "castles queenside, bringing the king to safety and the rook to the centre" else "castles kingside, tucking the king away and connecting the rooks")
        } else {
            val target = before.at(to)
            val enPassant = type == 'p' && Pos.file(from) != Pos.file(to) && target == ' '
            when {
                target != ' ' && prevUci != null && prevUci.length >= 4 && prevUci.substring(2, 4) == uci.substring(2, 4) ->
                    parts += 80 to "recaptures on ${sqName(to)}"
                target != ' ' -> parts += 80 to "takes the ${pn(target)} on ${sqName(to)}"
                enPassant -> parts += 80 to "captures en passant"
            }
            if (uci.length >= 5) { parts += 95 to "promotes to a ${pn(uci[4])}"; motifs += Motif.PROMOTION }

            // Answering a check
            if (before.inCheck(mover)) parts += 88 to when {
                type == 'k' -> "steps out of check"
                target != ' ' -> "removes the checking piece"
                else -> "blocks the check"
            }
            // Threat handling
            val hangBefore = Tactics.hanging(before, mover)
            if (hangBefore.any { it.target == from } && type != 'k' && target == ' ') parts += 70 to "rescues the attacked ${pn(piece)}"
            val hangAfter = Tactics.hanging(after, mover).map { it.target }.toSet()
            hangBefore.filter { it.target != from && it.target !in hangAfter && after.at(it.target) == it.piece }
                .maxByOrNull { Pos.value(it.piece) }?.let { parts += 68 to "defends the ${pn(it.piece)} on ${sqName(it.target)}" }

            // Passed pawns
            val enemyPassed = fb.of(opp).passed
            enemyPassed.firstOrNull { ep -> Pos.file(ep) == Pos.file(to) && Features.relRank(ep, opp) + 1 == Features.relRank(to, opp) }
                ?.let { parts += 66 to "blockades the passed pawn on ${sqName(it)}, stopping it in its tracks"; motifs += Motif.PASSED_PAWN }
            if (target == ' ') {
                enemyPassed.firstOrNull { it in after.attacks(to) && after.at(it) == before.at(it) }
                    ?.let { parts += 64 to "attacks the dangerous passed pawn on ${sqName(it)}"; motifs += Motif.PASSED_PAWN }
            }
            val newPassed = fa.of(mover).passed.filter { s -> fb.of(mover).passed.none { Pos.file(it) == Pos.file(s) } }
                .filter { Features.relRank(it, mover) >= 4 || phase == GamePhase.ENDGAME }
            newPassed.firstOrNull()?.let { parts += 72 to "creates a passed pawn on ${sqName(it)}"; motifs += Motif.PASSED_PAWN }
            if (type == 'p' && from in fb.of(mover).passed) { parts += 60 to "pushes the passed pawn closer to promotion"; motifs += Motif.PASSED_PAWN }

            // Development, centre, files, kings
            val home = Features.relRank(from, mover) == 1
            if (type in "nb" && home && phase == GamePhase.OPENING && target == ' ') { parts += 40 to "develops the ${pn(piece)}"; motifs += Motif.DEVELOPMENT }
            if (type == 'p' && sqName(to) in setOf("d4", "e4", "d5", "e5") && target == ' ') { parts += 45 to "stakes a claim in the centre"; motifs += Motif.CENTER }
            if (type == 'p' && target == ' ' && after.attacks(to).any { after.at(it) == (if (opp == Color.WHITE) 'P' else 'p') }) {
                parts += 50 to "challenges the enemy pawns (a pawn break that opens lines)"; motifs += Motif.PAWN_STRUCTURE
            }
            if (type == 'r') {
                val filePawns = (1..8).map { after.at(Pos.sq(Pos.file(to), it)) }
                if (Pos.file(from) != Pos.file(to)) when {
                    filePawns.none { it.lowercaseChar() == 'p' } -> { parts += 45 to "takes the open ${'a' + Pos.file(to)}-file"; motifs += Motif.OPEN_FILE }
                    filePawns.none { it == (if (mover == Color.WHITE) 'P' else 'p') } -> parts += 40 to "puts the rook on the half-open ${'a' + Pos.file(to)}-file"
                }
                if (Features.relRank(to, mover) == 7 && Features.relRank(from, mover) != 7) parts += 50 to "invades the 7th rank"
            }
            if (type == 'k' && phase == GamePhase.ENDGAME && kingDist(after, mover) < kingDist(before, mover)) {
                parts += 45 to "brings the king toward the centre – in endgames the king is a fighting piece"
            }
            if (type == 'n' && to in fa.of(mover).outposts) { parts += 55 to "lands on an outpost where no enemy pawn can attack it"; motifs += Motif.OUTPOST }

            // Activity of the moved piece
            if (type in "nbrq" && target == ' ' && !(home && phase == GamePhase.OPENING)) {
                val mobB = before.attacks(from).count { before.colorAt(it) != mover }
                val mobA = after.attacks(to).count { after.colorAt(it) != mover }
                if (mobA - mobB >= 3) parts += 35 to (if (mobA >= mobB * 2) "brings the ${pn(piece)} to a far more active square" else "improves the ${pn(piece)}")
                if (type == 'n' && (Pos.file(to) == 0 || Pos.file(to) == 7) && Pos.file(from) in 1..6) downsides += "a knight on the rim controls few squares"
            }

            // Purpose of quiet moves
            if (target == ' ' && type == 'p') {
                val own = if (mover == Color.WHITE) 'P' else 'p'
                after.attacks(to).filter { after.at(it) == own && Pos.name(it)[0] in "cdef" && parts.none { p -> p.second.contains(sqName(it)) } }.firstOrNull()
                    ?.let { parts += 38 to "supports the pawn on ${sqName(it)}" }
                val bishopHome = if (mover == Color.WHITE) mapOf(6 to "f1", 1 to "c1") else mapOf(6 to "f8", 1 to "c8")
                bishopHome[Pos.file(to)]?.let { h ->
                    if (Features.relRank(to, mover) == 3 && before.at(Pos.index(h)).lowercaseChar() == 'b') parts += 42 to "prepares to fianchetto the bishop"
                }
                val enemyMinors = after.piecesOf(opp).filter { after.at(it).lowercaseChar() in "nb" }
                after.attacks(to).firstOrNull { sq -> after.isEmpty(sq) && enemyMinors.any { sq in after.attacks(it) } && Features.relRank(sq, mover) in 3..5 }
                    ?.let { parts += 36 to "takes the ${sqName(it)} square away from the enemy pieces" }
                if (before.hasCastled(mover) && Tactics.backRankWeak(before, mover) && !Tactics.backRankWeak(after, mover)) parts += 37 to "gives the king an escape square"
                val opened = after.piecesOf(mover).filter { it != to && after.at(it).lowercaseChar() in "bq" && after.attacks(it).size >= before.attacks(it).size + 2 }
                    .sortedBy { Pos.value(after.at(it)) }
                opened.firstOrNull()?.let { parts += 33 to "opens the diagonal for the ${pn(after.at(it))}" }
            }
            if (target == ' ' && type in "nbrq") {
                val k = after.kingSq(opp)
                if (k >= 0) {
                    val zone = (0 until 64).filter { maxOf(abs(Pos.file(it) - Pos.file(k)), abs(Pos.rank(it) - Pos.rank(k))) <= 1 }
                    val nowHits = after.attacks(to).count { it in zone }
                    val wasHits = before.attacks(from).count { it in zone }
                    if (nowHits >= 2 && nowHits > wasHits) parts += 40 to "aims at the enemy king"
                }
                Principles.structure(after)?.let { st ->
                    val pawnKeys = st.keysFor(mover).filter { !it.startsWith("N") }.map { Pos.index(it) }
                    pawnKeys.firstOrNull { it in after.attacks(to) && it !in before.attacks(from) }
                        ?.let { parts += 37 to "supports the thematic ${sqName(it)} advance" }
                }
                if (type == 'r' || type == 'q') {
                    val rookChar = if (mover == Color.WHITE) 'R' else 'r'
                    fun connected(p: Pos): Boolean {
                        val rooks = p.piecesOf(mover).filter { p.at(it) == rookChar && Features.relRank(it, mover) == 1 }
                        if (rooks.size != 2) return false
                        val (a, b) = rooks.sorted()
                        return (a + 1 until b).all { p.isEmpty(it) }
                    }
                    if (connected(after) && !connected(before)) parts += 30 to "connects the rooks"
                }
            }

            // Tactics
            val fork = Tactics.fork(after, to)
            if (fork != null) {
                motifs += Motif.FORK
                parts += 90 to "forks " + fork.take(3).joinToString(" and ") { "the ${pn(it.piece)} on ${sqName(it.target)}" }
            } else if (target == ' ') {
                val t = Tactics.targetsOf(after, to).firstOrNull { it.piece.lowercaseChar() != 'k' }
                if (t != null) parts += 58 to "threatens the ${pn(t.piece)} on ${sqName(t.target)}"
                else {
                    // Pressure on weak points: targets attacked more often than they are defended.
                    val weak = after.attacks(to).filter { sq ->
                        after.colorAt(sq) == opp && after.at(sq).lowercaseChar() != 'k' && sq !in before.attacks(from) &&
                            after.attackers(sq, mover).size > after.attackers(sq, opp).size
                    }
                    if (weak.isNotEmpty()) parts += 52 to "puts pressure on ${weak.take(2).joinToString(" and ") { sqName(it) }}"
                }
            }
            // Only pins that matter: a piece (not a pawn) pinned to the king, queen or rook behind it.
            Tactics.pins(after, mover).firstOrNull { pin ->
                pin.pinner == to && after.at(pin.pinned).lowercaseChar() != 'p' && after.at(pin.behind).lowercaseChar() in "kqr"
            }?.let { pin ->
                if (pin.skewer) { motifs += Motif.SKEWER; parts += 85 to "skewers the ${pn(after.at(pin.pinned))} and the ${pn(after.at(pin.behind))}" }
                else { motifs += Motif.PIN; parts += 75 to "pins the ${pn(after.at(pin.pinned))} on ${sqName(pin.pinned)} to the ${pn(after.at(pin.behind))}" }
            }
            val disc = Tactics.discovered(before, after, to, mover)
            if (disc.isNotEmpty()) { motifs += Motif.DISCOVERED; parts += 82 to "uncovers an attack on the ${pn(disc.first().piece)}" }
            if (type != 'k' && type != 'p' && target == ' ' && before.attackers(to, opp).any { before.at(it).lowercaseChar() == type } &&
                after.attackers(to, mover).isNotEmpty()
            ) { parts += 30 to "offers to trade ${pn(piece)}s"; motifs += Motif.TRADE }

            // Downsides of pawn moves
            if (type == 'p') {
                if (fb.queensOn && fb.of(mover).kingSafety - fa.of(mover).kingSafety >= 15) { downsides += "it loosens the pawn cover around the king"; motifs += Motif.KING_SAFETY }
                val oldHoles = Strategy.holes(before, mover)
                val enemyMinorsNow = after.piecesOf(opp).filter { after.at(it).lowercaseChar() in "nb" }
                val newHoles = Strategy.holes(after, mover).filter { h -> h !in oldHoles && Pos.file(h) in 2..5 && enemyMinorsNow.any { h in after.attacks(it) } }
                if (newHoles.isNotEmpty() && phase != GamePhase.ENDGAME) downsides += "it gives up control of ${sqName(newHoles.first())} for good"
                val oldWeak = Strategy.backward(before, mover) + fb.of(mover).isolated
                val newWeak = (Strategy.backward(after, mover) + fa.of(mover).isolated).filter { it !in oldWeak && it !in fa.of(mover).passed }
                if (newWeak.isNotEmpty()) downsides += "it leaves a weak pawn on ${sqName(newWeak.first())}"
            }
        }
        if (san.endsWith("#")) { motifs += Motif.MATE; return "delivers checkmate" to motifs.distinct() }
        else if (san.contains('+')) { parts += 20 to "gives check"; motifs += Motif.CHECK }

        val chosen = parts.sortedByDescending { it.first }.map { it.second }.distinct().take(3).toMutableList()
        if (chosen.isEmpty()) {
            chosen += when {
                type == 'k' -> "moves the king to ${sqName(to)}"
                Features.relRank(to, mover) < Features.relRank(from, mover) -> "regroups the ${pn(piece)} to ${sqName(to)}"
                else -> "moves the ${pn(piece)} to ${sqName(to)}"
            }
        }
        val text = joinParts(chosen) + if (withDownsides && downsides.isNotEmpty()) ", but ${downsides.distinct().take(2).joinToString(" and ")}" else ""
        return text to motifs.distinct()
    }

    private fun kingDist(p: Pos, c: Color): Int {
        val k = p.kingSq(c); if (k < 0) return 4
        return maxOf(abs(Pos.file(k) * 2 - 7), abs(Pos.rank(k) * 2 - 9)) / 2
    }

    /** "Black is clearly better" etc. from White's expected score. */
    fun evalWords(esWhite: Double): String = when {
        esWhite >= 0.92 -> "White is winning"
        esWhite >= 0.75 -> "White is clearly better"
        esWhite >= 0.60 -> "White is somewhat better"
        esWhite > 0.40 -> "the position is balanced"
        esWhite > 0.25 -> "Black is somewhat better"
        esWhite > 0.08 -> "Black is clearly better"
        else -> "Black is winning"
    }

    /** Evaluation, material, king safety, activity (pawn structure is in [Strategy.structure]). */
    fun picture(p: Pos, f: PositionFeatures, esWhite: Double?): List<String> {
        val out = ArrayList<String>()
        val w = f.white; val b = f.black
        val diff = w.material - b.material
        val unbalanced = w.rooks != b.rooks || w.minors != b.minors || w.queens != b.queens
        val mat = when {
            diff == 0 && unbalanced -> "Material is level but unbalanced (${composition(w)} vs ${composition(b)})."
            diff == 0 -> "Material is level."
            else -> "${if (diff > 0) "White" else "Black"} is up ${materialWords(diff)}" + (if (unbalanced) " (${composition(w)} vs ${composition(b)})." else ".")
        }
        out += if (esWhite != null) "${evalWords(esWhite).replaceFirstChar { it.uppercase() }}. $mat" else mat
        if (f.queensOn || w.rooks + b.rooks > 0) {
            val ks = w.kingSafety - b.kingSafety
            if (abs(ks) >= 20) {
                val weak = if (ks < 0) "White" else "Black"
                val wf = if (ks < 0) w else b
                val reason = when {
                    wf.kingZoneAttacks >= 4 -> "enemy pieces are already aiming at it"
                    wf.shieldPawns <= 1 -> "its pawn cover is thin"
                    !wf.castled -> "it has not castled"
                    else -> "it has few defenders"
                }
                out += "$weak's king is the more exposed one – $reason."
            }
        }
        val mob = w.mobility - b.mobility
        val opening = w.undeveloped + b.undeveloped >= 4
        if (abs(mob) >= 8 && !opening) out += "${if (mob > 0) "White" else "Black"}'s pieces are clearly more active."
        val sp = w.space - b.space
        if (abs(sp) >= 6 && abs(mob) < 8 && !opening) out += "${if (sp > 0) "White" else "Black"} controls more space in the opponent's half."
        if (w.bishopPair != b.bishopPair && !opening) out += "${if (w.bishopPair) "White" else "Black"} has the bishop pair – a long-term plus in open positions."
        if (!opening && w.undeveloped != b.undeveloped && maxOf(w.undeveloped, b.undeveloped) >= 2) {
            out += "${if (w.undeveloped > b.undeveloped) "White" else "Black"} is behind in development."
        }
        return out
    }

    private fun composition(s: SideFeatures): String {
        val parts = ArrayList<String>()
        if (s.queens > 0) parts += if (s.queens == 1) "Q" else "${s.queens}Q"
        if (s.rooks > 0) parts += "${s.rooks}R"
        if (s.minors > 0) parts += "${s.minors} minor${if (s.minors > 1) "s" else ""}"
        return parts.joinToString("+").ifEmpty { "pawns" }
    }

    private fun symbolFor(l: MoveLabel?, onlyMove: Boolean, sacrifice: Boolean): String = when (l) {
        MoveLabel.BEST -> if (sacrifice) "!!" else if (onlyMove) "!" else "★"
        MoveLabel.EXCELLENT -> "✓"
        MoveLabel.GOOD -> "✓"
        MoveLabel.INACCURACY -> "?!"
        MoveLabel.MISTAKE -> "?"
        MoveLabel.BLUNDER -> "??"
        null -> "·"
    }

    private fun toneFor(l: MoveLabel?): Tone = when (l) {
        MoveLabel.BEST -> Tone.GREAT
        MoveLabel.EXCELLENT, MoveLabel.GOOD -> Tone.GOOD
        MoveLabel.INACCURACY -> Tone.DUBIOUS
        MoveLabel.MISTAKE -> Tone.BAD
        MoveLabel.BLUNDER -> Tone.TERRIBLE
        null -> Tone.NEUTRAL
    }

    private fun arrowOf(uci: String?, kind: ArrowKind): Arrow? {
        if (uci == null || uci.length < 4) return null
        return runCatching { Arrow(Pos.index(uci.substring(0, 2)), Pos.index(uci.substring(2, 4)), kind) }.getOrNull()
    }

    private fun describeOrNull(p: Pos, uci: String?, san: String?, side: Color, phase: GamePhase, prev: String?): String? {
        if (uci == null || san == null) return null
        return runCatching { describe(p, uci, san, side, phase, prev, withDownsides = false).first }.getOrNull()
    }

    private fun severity(l: MoveLabel?): String = when (l) {
        MoveLabel.BLUNDER -> "a serious mistake"
        MoveLabel.MISTAKE -> "a mistake"
        MoveLabel.INACCURACY -> "a small inaccuracy"
        else -> ""
    }

    private fun engineNote(m: MoveFacts): String? {
        fun ev(l: EngineLine?): String? = l?.let {
            when {
                it.mateWhite != null -> "${if (it.mateWhite > 0) "+" else "−"}M${abs(it.mateWhite)}"
                it.cpWhite != null -> String.format(Locale.US, "%+.1f", it.cpWhite / 100.0).replace("-", "−")
                else -> null
            }
        }
        val b = ev(m.best); val a = ev(m.reply)
        return if (b == null && a == null) null else "Engine (White's view): ${b ?: "?"} before → ${a ?: "?"} after"
    }

    /** The mover's own follow-up moves in the engine's continuation after the played move. */
    private fun followUp(after: Pos, reply: EngineLine?, mover: Color, phase: GamePhase): String? {
        val pv = reply?.pvUci ?: return null
        val san = reply.pvSan
        if (pv.size < 2 || san.size < 2) return null
        var p = after.play(pv[0]) ?: return null
        val mine = ArrayList<String>()
        val desc = describeOrNull(p, pv[1], san[1], mover, phase, pv[0])
        mine += san[1]
        if (pv.size >= 4 && san.size >= 4) {
            p = p.play(pv[1])?.play(pv[2]) ?: return null
            mine += san[3]
        }
        if (desc == null || vacuous(desc)) return null
        return "The idea is to follow up with ${mine.joinToString(" and ")} – ${san[1]} $desc."
    }

    fun comment(m: MoveFacts, ctx: AnnotationContext = AnnotationContext()): MoveComment {
        val before = Pos.fromFen(m.fenBefore)
        val after = Pos.fromFen(m.fenAfter)
        val opp = m.mover.opposite()
        val me = who(m.mover)
        val them = who(opp)
        val featBefore = Features.of(before)
        val featAfter = Features.of(after)
        val (what, motifs0) = describe(before, m.uci, m.san, m.mover, m.phase, m.prevUci)
        val motifs = motifs0.toMutableList()
        val annotation = ArrayList<String>()
        val opponent = ArrayList<String>()
        val marks = ArrayList<Mark>()
        val seed = m.ply

        val winBefore = m.esBeforeWhite?.let { if (m.mover == Color.WHITE) it else 1 - it }
        val winAfter = m.esAfterWhite?.let { if (m.mover == Color.WHITE) it else 1 - it }
        val book = m.book
        val inBook = book?.inBook == true
        val playedIsBest = m.best?.first == m.uci || m.label == MoveLabel.BEST
        // "Only move": the alternative changes the result category, not just the margin.
        val bestForMover = winBefore ?: 0.5
        val onlyMove = playedIsBest && (m.topTwoGap ?: 0.0) >= 0.2 && bestForMover - (m.topTwoGap ?: 0.0) < 0.35 && bestForMover >= 0.3
        val bad = !inBook && (m.label == MoveLabel.MISTAKE || m.label == MoveLabel.BLUNDER)
        val dubious = !inBook && m.label == MoveLabel.INACCURACY
        val best = m.best
        val reply = m.reply
        val fromSq = Pos.index(m.uci.substring(0, 2))
        val toSq = Pos.index(m.uci.substring(2, 4))

        val playedLine = listOf(m.uci) + reply?.pvUci.orEmpty()
        val bestLine = best?.pvUci.orEmpty()
        val playedOut = Tactics.outcome(before, playedLine, m.mover, 8)
        val bestOut = if (bestLine.isEmpty()) null else Tactics.outcome(before, bestLine, m.mover, 8)
        val horizon = minOf(8, playedLine.size, if (bestLine.isEmpty()) 8 else bestLine.size).coerceAtLeast(1)
        val playedEven = Tactics.outcome(before, playedLine, m.mover, horizon).final
        val bestEven = if (bestLine.isEmpty()) null else Tactics.outcome(before, bestLine, m.mover, horizon).final

        val stillMating0 = reply?.mateFor(m.mover)?.takeIf { it > 0 }
        val sacrifice = playedIsBest && (playedOut.materialDelta >= 0 || stillMating0 != null) &&
            Pos.value(before.at(toSq)) < Pos.value(before.at(fromSq)) &&
            Tactics.hanging(after, m.mover).any { it.target == toSq && Pos.value(it.piece) >= 3 } && (winAfter ?: 0.0) >= 0.5
        val hangBefore = Tactics.hanging(before, m.mover).map { it.target }.toSet()
        val newlyHanging = Tactics.hanging(after, m.mover)
            .filter { Pos.value(it.piece) >= 3 && it.target !in hangBefore && !(sacrifice && it.target == toSq) }
            .filter { !(it.target == toSq && Pos.value(before.at(toSq)) >= Pos.value(it.piece)) }
            .distinctBy { it.target }
        val replyMate = reply?.mateFor(opp)?.takeIf { it > 0 }
        val bestMate = best?.mateFor(m.mover)?.takeIf { it > 0 }
        val stillMating = reply?.mateFor(m.mover)?.takeIf { it > 0 }

        // Structure: named structure after the move, and whether this move is one of its thematic ideas.
        val named = Principles.structure(after)
        val movedType = before.at(fromSq).lowercaseChar()
        val recapture = !before.isEmpty(toSq) && m.prevUci != null && m.prevUci.length >= 4 && m.prevUci.substring(2, 4) == m.uci.substring(2, 4)
        val thematic = named != null && !m.san.contains('x') && named.keysFor(m.mover).any { k ->
            if (k.startsWith("N")) movedType == 'n' && k.substring(1) == Pos.name(toSq) else movedType == 'p' && k == Pos.name(toSq)
        }
        val structureChanged = named?.name != ctx.previousStructure && named != null && m.ply > 6

        val tacticMotif = motifs.any { it in setOf(Motif.FORK, Motif.PIN, Motif.SKEWER, Motif.DISCOVERED, Motif.MATE, Motif.PROMOTION) }
        val structuralMove = motifs.any { it in setOf(Motif.PASSED_PAWN, Motif.PAWN_STRUCTURE, Motif.CASTLING, Motif.OUTPOST, Motif.OPEN_FILE, Motif.KING_SAFETY) }
        val isKey = bad || dubious || onlyMove || sacrifice || tacticMotif || m.san.endsWith("#") ||
            (playedIsBest && playedOut.materialDelta >= 2 && !recapture) || thematic || structureChanged ||
            (book != null && !inBook && ctx.outOfBookPly == null) || (structuralMove && !inBook)

        // ---------- Headline ----------
        val intentShort = what.substringBefore(",").substringBefore(" and ").replaceFirstChar { it.uppercase() }
        val lostMine = netLost(playedOut.lostByPerspective, playedOut.lostByOpponent)
        val wonTheirs = netLost(playedOut.lostByOpponent, playedOut.lostByPerspective)
        val bestWins = bestOut?.let { netLost(it.lostByOpponent, it.lostByPerspective) }.orEmpty()
        val headline: String = when {
            m.san.endsWith("#") -> "Checkmate"
            inBook && book != null && book.mainMove?.uci == m.uci -> "Book move – the main line"
            inBook -> "Book move"
            replyMate != null && bad -> "Overlooks a mating attack"
            replyMate != null -> "Forced – but mate is coming"
            bestMate != null && !playedIsBest && stillMating == null && (bad || dubious) -> "Misses a forced mate"
            bad && playedOut.materialDelta <= -2 && (bestOut?.materialDelta ?: 0) - playedOut.materialDelta >= 2 ->
                "Drops ${lostText(lostMine) ?: materialWords(playedOut.materialDelta)}"
            (bad || dubious) && bestOut != null && bestOut.materialDelta >= 2 && playedOut.materialDelta < bestOut.materialDelta - 1 ->
                "Misses a chance to win ${lostText(bestWins) ?: "material"}"
            bad -> "${severity(m.label).replaceFirstChar { it.uppercase() }}: the initiative passes to $them"
            dubious -> "Imprecise – ${best?.firstSan ?: "another move"} was stronger"
            sacrifice -> "A strong sacrifice"
            onlyMove -> "The only move"
            thematic && named != null -> "The thematic ${m.san} of the ${named.name}"
            Motif.FORK in motifs -> "A fork"
            playedIsBest && playedOut.materialDelta >= 2 && !recapture && !before.isEmpty(toSq) &&
                Pos.value(before.at(toSq)) >= Pos.value(before.at(fromSq)) -> "Wins ${lostText(wonTheirs) ?: "material"}"
            playedIsBest && playedOut.materialDelta >= 2 && !recapture -> "Starts a winning sequence"
            else -> intentShort
        }

        // ---------- Annotation ----------
        val mv = "${moveNo(m.ply)}${m.san}"
        if (m.san.endsWith("#")) {
            annotation += "$mv ends the game – the king has no escape."
        } else if (inBook && book != null) {
            val share = (book.share * 100).roundToInt()
            val role = when {
                book.mainMove?.uci == m.uci -> "the main line"
                share >= 15 -> "a popular alternative"
                share >= 3 -> "a respectable sideline"
                else -> "a rare sideline"
            }
            annotation += "$mv is $role of the opening: it appears in ${formatCount(book.played?.games ?: 0)} master games${if (share > 0) " ($share% of games from this position)" else ""}."
            annotation += "It ${what}."
            book.openingName?.takeIf { it != ctx.lastOpeningName }?.let { annotation += "Opening: $it." }
        } else if (bad || dubious) {
            // Capablanca-style: intent, then the concrete flaw, then the better idea and why.
            val intent = describeOrNull(before, m.uci, m.san, m.mover, m.phase, m.prevUci) ?: what
            val flaw: String? = when {
                replyMate != null && reply != null -> "it overlooks ${numbered(m.ply + 1, reply.pvSan, 6)}, a mating attack"
                playedOut.materialDelta <= -2 && reply != null && reply.pvSan.isNotEmpty() ->
                    "after ${numbered(m.ply + 1, reply.pvSan, 5)} $them wins ${lostText(lostMine) ?: materialWords(playedOut.materialDelta)}"
                newlyHanging.isNotEmpty() -> newlyHanging.first().let { h -> "it leaves the ${pn(h.piece)} on ${sqName(h.target)} without enough protection" }
                reply != null && reply.pvSan.isNotEmpty() -> {
                    val aw = describeOrNull(after, reply.first, reply.firstSan, opp, m.phase, m.uci)?.takeUnless { vacuous(it) }
                    val rOut = Tactics.outcome(after, reply.pvUci, opp, minOf(8, reply.pvUci.size))
                    val gains = Strategy.contrast(opp, rOut.final, after).take(2)
                    when {
                        aw != null && gains.isNotEmpty() -> "it allows ${reply.pvSan.first()}, which $aw – and then ${Strategy.joinReasons(gains)}"
                        aw != null -> "it allows ${reply.pvSan.first()}, which $aw"
                        gains.isNotEmpty() -> "after ${numbered(m.ply + 1, reply.pvSan, 3)}, ${Strategy.joinReasons(gains)}"
                        else -> null
                    }
                }
                else -> null
            }
            if (newlyHanging.isNotEmpty()) motifs += Motif.HANGING
            if (playedOut.materialDelta <= -2) motifs += Motif.LOSES_MATERIAL
            if (replyMate != null) motifs += Motif.MATE_THREAT

            var better: String? = null
            if (best != null && best.pvSan.isNotEmpty() && bestEven != null) {
                val bw = describeOrNull(before, best.first, best.firstSan, m.mover, m.phase, m.prevUci)?.takeUnless { vacuous(it) }
                val reasons = Strategy.contrast(m.mover, bestEven, playedEven)
                val why = when {
                    bestMate != null -> "it forces mate: ${numbered(m.ply, best.pvSan, 7)}"
                    reasons.isNotEmpty() -> "after ${numbered(m.ply, best.pvSan, 4)}, ${Strategy.joinReasons(reasons)}"
                    else -> "${numbered(m.ply, best.pvSan, 4)} keeps the position under control"
                }
                val lead = if (m.label == MoveLabel.INACCURACY) "More precise was" else "Correct was"
                better = "$lead ${best.pvSan.first()}${bw?.let { ", which $it" } ?: ""}: $why."
                runCatching { describe(before, best.first!!, best.pvSan.first(), m.mover, m.phase, m.prevUci).second }.getOrDefault(emptyList())
                    .filter { it in setOf(Motif.FORK, Motif.PIN, Motif.SKEWER, Motif.DISCOVERED, Motif.MATE) }.forEach { motifs += it }
            }
            if (flaw != null) {
                annotation += "$mv $intent, but $flaw."
                better?.let { annotation += it }
            } else {
                annotation += "$mv $intent." + (better?.let { " $it" } ?: "")
            }
        } else if (isKey) {
            val first = when {
                sacrifice -> "$mv $what – a genuine sacrifice: the piece is left to be taken because the follow-up is worth more."
                onlyMove -> "$mv $what. It is the only move here – the alternatives run into trouble."
                else -> "$mv $what."
            }
            annotation += first
            if (named != null && (thematic || structureChanged)) {
                annotation += if (thematic) "This is exactly what the ${named.name} calls for. $me's plan: ${named.planFor(m.mover)}."
                else "The pawn structure is now a ${named.name}. ${named.summary}"
            }
            followUp(after, reply, m.mover, m.phase)?.let { annotation += it }
            // Why not the alternative – only where it matters.
            val second = m.second
            if ((onlyMove || (m.topTwoGap ?: 0.0) >= 0.06) && second != null && second.pvSan.isNotEmpty() && second.first != m.uci) {
                val h2 = minOf(8, playedLine.size, second.pvUci.size).coerceAtLeast(1)
                val pOut = Tactics.outcome(before, playedLine, m.mover, h2).final
                val sOut = Tactics.outcome(before, second.pvUci, m.mover, h2).final
                val reasons = Strategy.contrast(m.mover, pOut, sOut)
                if (reasons.isNotEmpty()) annotation += "${pick(seed, "The alternative", "The tempting", "The natural")} ${second.pvSan.first()} is weaker: with the game move, ${Strategy.joinReasons(reasons)}."
            }
            if (onlyMove) motifs += Motif.ONLY_MOVE
        } else {
            // Routine move: one line, like an annotator would.
            val lead = when {
                m.label == MoveLabel.BEST || m.label == MoveLabel.EXCELLENT -> pick(seed, "A good move:", "Accurate:", "Well played:", "Solid:")
                m.label == MoveLabel.GOOD -> pick(seed, "Reasonable:", "Playable:", "A sensible choice:")
                else -> ""
            }
            annotation += "${if (lead.isNotEmpty()) "$lead " else ""}$mv $what." +
                (if (m.label == MoveLabel.GOOD && best?.firstSan != null) " ${best.firstSan} was a touch more accurate." else "")
        }
        if (stillMating != null && !m.san.endsWith("#")) annotation += "$me keeps a forced mate."

        // ---------- Opponent's idea ----------
        if (reply != null && reply.first != null && reply.pvSan.isNotEmpty() && !m.san.endsWith("#") && isKey && !(bad || dubious)) {
            val desc = describeOrNull(after, reply.first, reply.firstSan, opp, m.phase, m.uci)
            if (desc != null && !vacuous(desc)) opponent += "$them will answer ${reply.pvSan.first()}, which $desc."
        }
        newlyHanging.forEach { marks += Mark(it.target, MarkKind.HANGING) }

        // ---------- Principle ----------
        val principleObj = if (inBook && !isKey) null else Principles.principleFor(
            Principles.Context(
                m.ply, m.mover, m.phase, before, after, m.uci, m.san, featBefore, featAfter, m.esAfterWhite,
                error = bad || dubious, movedBefore = fromSq in ctx.movedSquares, recapture = recapture,
                good = playedIsBest || m.label == MoveLabel.EXCELLENT,
            ),
        )?.takeIf { "${it.id}:${m.mover}" !in ctx.usedPrinciples }
        val principle = principleObj?.text

        // ---------- Context ----------
        val context: String? = when {
            book != null && !inBook && ctx.outOfBookPly == null && m.ply <= 40 -> {
                val alts = book.moves.sortedByDescending { it.games }.take(2).joinToString(" or ") { it.san }
                "${pick(seed, "Here the game leaves theory.", "This is where the game leaves the master database.")}" +
                    (if (alts.isNotEmpty()) " Masters usually play $alts here." else "")
            }
            featBefore.queensOn && !featAfter.queensOn -> "The queens are off. Without them king safety matters less, and the structure and king activity become decisive."
            m.timeTrouble -> m.clockAfterCs?.let { "$me was short of time here (${it / 100}s left)." }
            bad && m.moveTimeCs != null && m.moveTimeCs < 300 && m.phase != GamePhase.OPENING ->
                "Played in ${String.format(Locale.US, "%.0f", m.moveTimeCs / 100.0)}s – a critical moment that deserved more thought."
            else -> null
        }
        if (m.timeTrouble) motifs += Motif.TIME_TROUBLE

        val arrows = listOfNotNull(
            arrowOf(m.uci, ArrowKind.PLAYED),
            if (!playedIsBest && !inBook) arrowOf(best?.first, ArrowKind.BEST) else null,
            arrowOf(reply?.first, ArrowKind.THREAT),
        )
        val structure = Strategy.structure(after, Color.WHITE, featAfter) + Strategy.structure(after, Color.BLACK, featAfter)
        val plans = ArrayList<String>()
        if (named != null && named.name != "Open centre") {
            plans += "White: ${named.whitePlan}."
            plans += "Black: ${named.blackPlan}."
        }
        plans += Strategy.plans(after, featAfter, m.mover, m.esAfterWhite).take(2) + Strategy.plans(after, featAfter, opp, m.esAfterWhite).take(2)
        val symbol = when {
            inBook -> "📖"
            else -> symbolFor(if (bad || dubious || !inBook) m.label else null, onlyMove, sacrifice)
        }
        return MoveComment(
            ply = m.ply, symbol = symbol, headline = headline, principleId = principleObj?.let { "${it.id}:${m.mover}" },
            tone = if (inBook) Tone.GOOD else toneFor(m.label), isKey = isKey,
            annotation = annotation, principle = principle, context = context, opponent = opponent,
            motifs = motifs.distinct(), arrows = arrows, marks = marks,
            bestLine = best?.pvSan?.takeIf { it.isNotEmpty() }?.let { numbered(m.ply, it, 8) },
            replyLine = reply?.pvSan?.takeIf { it.isNotEmpty() }?.let { numbered(m.ply + 1, it, 8) },
            bestLineUci = best?.pvUci.orEmpty(), replyLineUci = reply?.pvUci.orEmpty(),
            engineNote = engineNote(m),
            moverWinBefore = winBefore, moverWinAfter = winAfter,
            picture = picture(after, featAfter, m.esAfterWhite),
            structureName = named?.name, structureSummary = named?.summary,
            structure = structure.take(5),
            pieces = Strategy.pieceLines(after, featAfter),
            plans = plans.distinct().take(5),
            features = featAfter,
        )
    }

    private fun pick(seed: Int, vararg options: String) = Principles.pick(seed, *options)

    /** Descriptions that say nothing beyond the move itself. */
    fun vacuous(d: String): Boolean = d.startsWith("moves the") || d.startsWith("regroups the") || d == "is played"

    fun formatCount(n: Long): String = when {
        n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1e6)
        n >= 10_000 -> "${n / 1000}k"
        n >= 1_000 -> String.format(Locale.US, "%,d", n)
        else -> n.toString()
    }
}
