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
    /** What the move does on the board, in plain words. */
    val whatItDoes: String,
    /** Why it is right or wrong: the reasoning, compared with the alternative. */
    val why: List<String>,
    /** What the opponent wants now, and why. */
    val opponent: List<String>,
    /** Clock, only-move and winning-chance notes. */
    val notes: List<String>,
    val motifs: List<Motif>,
    val arrows: List<Arrow>,
    val marks: List<Mark>,
    /** Best line in SAN, starting with the best move, with move numbers. */
    val bestLine: String?,
    /** Opponent's best answer to the played move, with move numbers. */
    val replyLine: String?,
    val bestLineUci: List<String>,
    val replyLineUci: List<String>,
    val moverWinBefore: Double?,
    val moverWinAfter: Double?,
    /** Evaluation, material, king safety, activity after the move. */
    val picture: List<String>,
    /** Pawn structure notes for both sides (with why they matter). */
    val structure: List<String>,
    /** Best/worst piece per side. */
    val pieces: List<String>,
    /** Plans for both sides. */
    val plans: List<String>,
    val features: PositionFeatures,
) {
    /** Flat text, kept for exports and tests. */
    val body: List<String> get() = listOf(whatItDoes) + why + opponent + notes
}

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

    private fun lostText(pieces: List<Char>): String? {
        if (pieces.isEmpty()) return null
        val main = pieces.filter { it != 'p' }
        return when {
            main.isEmpty() -> if (pieces.size == 1) "a pawn" else "${pieces.size} pawns"
            main.size == 1 && pieces.size == 1 -> "the ${pn(main[0])}"
            main.size == 1 -> "the ${pn(main[0])} and ${pieces.size - 1} pawn${if (pieces.size > 2) "s" else ""}"
            else -> main.joinToString(" and ") { "a ${pn(it)}" }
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

            // Threat handling
            val hangBefore = Tactics.hanging(before, mover)
            if (hangBefore.any { it.target == from } && type != 'k') parts += 70 to "rescues the attacked ${pn(piece)}"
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
            if (type in "nbrq") {
                val mobB = before.attacks(from).count { before.colorAt(it) != mover }
                val mobA = after.attacks(to).count { after.colorAt(it) != mover }
                if (mobA - mobB >= 3) parts += 35 to "activates the ${pn(piece)} (${mobB} → ${mobA} squares)"
                if (type == 'n' && (Pos.file(to) == 0 || Pos.file(to) == 7) && Pos.file(from) in 1..6) downsides += "a knight on the rim controls few squares"
            }

            // Tactics
            val fork = Tactics.fork(after, to)
            if (fork != null) {
                motifs += Motif.FORK
                parts += 90 to "forks " + fork.take(3).joinToString(" and ") { "the ${pn(it.piece)} on ${sqName(it.target)}" }
            } else {
                Tactics.targetsOf(after, to).firstOrNull { it.piece.lowercaseChar() != 'k' }?.let {
                    parts += 58 to "threatens the ${pn(it.piece)} on ${sqName(it.target)}"
                }
            }
            Tactics.pins(after, mover).firstOrNull { it.pinner == to }?.let { pin ->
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
                val newHoles = Strategy.holes(after, mover).filter { it !in oldHoles && Pos.file(it) in 2..5 }
                if (newHoles.isNotEmpty() && phase != GamePhase.ENDGAME) downsides += "it gives up control of ${sqName(newHoles.first())} for good"
                val oldWeak = Strategy.backward(before, mover) + fb.of(mover).isolated
                val newWeak = (Strategy.backward(after, mover) + fa.of(mover).isolated).filter { it !in oldWeak }
                if (newWeak.isNotEmpty()) downsides += "it leaves a weak pawn on ${sqName(newWeak.first())}"
            }
        }
        if (san.endsWith("#")) { parts += 100 to "delivers checkmate"; motifs += Motif.MATE }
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
        out += if (esWhite != null) "${evalWords(esWhite).replaceFirstChar { it.uppercase() }} (White's winning chances ${pctText(esWhite)}). $mat" else mat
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
        if (abs(mob) >= 8 && !opening) out += "${if (mob > 0) "White" else "Black"}'s pieces are more active (${maxOf(w.mobility, b.mobility)} vs ${minOf(w.mobility, b.mobility)} available moves)."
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

    fun comment(m: MoveFacts): MoveComment {
        val before = Pos.fromFen(m.fenBefore)
        val after = Pos.fromFen(m.fenAfter)
        val opp = m.mover.opposite()
        val me = who(m.mover)
        val them = who(opp)
        val featAfter = Features.of(after)
        val (what, motifs0) = describe(before, m.uci, m.san, m.mover, m.phase, m.prevUci)
        val motifs = motifs0.toMutableList()
        val why = ArrayList<String>()
        val opponent = ArrayList<String>()
        val notes = ArrayList<String>()
        val marks = ArrayList<Mark>()

        val winBefore = m.esBeforeWhite?.let { if (m.mover == Color.WHITE) it else 1 - it }
        val winAfter = m.esAfterWhite?.let { if (m.mover == Color.WHITE) it else 1 - it }
        val playedIsBest = m.best?.first == m.uci || m.label == MoveLabel.BEST
        val onlyMove = playedIsBest && (m.topTwoGap ?: 0.0) >= 0.15
        val bad = m.label == MoveLabel.MISTAKE || m.label == MoveLabel.BLUNDER
        val dubious = m.label == MoveLabel.INACCURACY
        val best = m.best
        val reply = m.reply

        // Lines are measured at the same horizon so the comparison is fair.
        val playedLine = listOf(m.uci) + reply?.pvUci.orEmpty()
        val bestLine = best?.pvUci.orEmpty()
        val playedOut = Tactics.outcome(before, playedLine, m.mover, 8)
        val bestOut = if (bestLine.isEmpty()) null else Tactics.outcome(before, bestLine, m.mover, 8)
        // For "why" comparisons both lines are read at the same depth.
        val horizon = minOf(8, playedLine.size, if (bestLine.isEmpty()) 8 else bestLine.size).coerceAtLeast(1)
        val playedEven = Tactics.outcome(before, playedLine, m.mover, horizon).final
        val bestEven = if (bestLine.isEmpty()) null else Tactics.outcome(before, bestLine, m.mover, horizon).final
        val toSq = Pos.index(m.uci.substring(2, 4))
        val sacrifice = playedIsBest && playedOut.materialDelta >= 0 && before.isEmpty(toSq) &&
            Tactics.hanging(after, m.mover).any { it.target == toSq && Pos.value(it.piece) >= 3 } && (winAfter ?: 0.0) >= 0.5

        val hangBefore = Tactics.hanging(before, m.mover).map { it.target }.toSet()
        val newlyHanging = Tactics.hanging(after, m.mover)
            .filter { Pos.value(it.piece) >= 3 && it.target !in hangBefore && !(sacrifice && it.target == toSq) }
            .distinctBy { it.target }
        val replyMate = reply?.mateFor(opp)?.takeIf { it > 0 }
        val bestMate = best?.mateFor(m.mover)?.takeIf { it > 0 }
        val stillMating = reply?.mateFor(m.mover)?.takeIf { it > 0 }
        val gapPct = if (winBefore != null && winAfter != null) ((winBefore - winAfter) * 100).roundToInt() else null

        val headline: String = when {
            m.san.endsWith("#") -> "Checkmate! $me wins."
            replyMate != null && bad -> "Allows mate in $replyMate"
            bestMate != null && !playedIsBest && stillMating == null && (bad || dubious) -> "Misses mate in $bestMate"
            bad && playedOut.materialDelta <= -2 && (bestOut?.materialDelta ?: 0) - playedOut.materialDelta >= 2 ->
                "${if (m.label == MoveLabel.BLUNDER) "Blunder" else "Mistake"} – loses ${lostText(playedOut.lostByPerspective) ?: materialWords(playedOut.materialDelta)}"
            (bad || dubious) && bestOut != null && bestOut.materialDelta >= 2 && playedOut.materialDelta < bestOut.materialDelta - 1 ->
                "Misses a chance to win ${lostText(bestOut.lostByOpponent) ?: materialWords(bestOut.materialDelta)}"
            bad -> "${if (m.label == MoveLabel.BLUNDER) "Blunder" else "Mistake"} – hands $them the advantage"
            dubious -> "Inaccuracy – ${best?.firstSan?.let { "$it was more precise" } ?: "there was something better"}"
            sacrifice -> "Brilliant sacrifice!"
            onlyMove -> "Only move! Everything else ${if ((m.topTwoGap ?: 0.0) >= 0.3) "loses" else "spoils the position"}"
            playedIsBest && Motif.FORK in motifs -> "Best move – a fork!"
            playedIsBest && playedOut.materialDelta >= 2 -> "Best move – wins ${lostText(playedOut.lostByOpponent) ?: materialWords(playedOut.materialDelta)}"
            playedIsBest -> "Best move"
            m.label == MoveLabel.EXCELLENT -> "Excellent – practically as good as the best"
            m.label == MoveLabel.GOOD -> "Good, but ${best?.firstSan ?: "another move"} was a little better"
            else -> "Move played"
        }

        val whatItDoes = "${moveNo(m.ply)}${m.san} $what."

        // ---- WHY ----
        if (m.san.endsWith("#")) {
            why += "The king is in check and has no legal escape – the game is over."
        } else if (bad || dubious) {
            // 1) The concrete problem with the played move.
            if (reply != null && reply.pvSan.isNotEmpty()) {
                val line = numbered(m.ply + 1, reply.pvSan, 6)
                val answerWhat = describeOrNull(after, reply.first, reply.firstSan, opp, m.phase, m.uci)
                why += when {
                    replyMate != null -> { motifs += Motif.MATE_THREAT; "What goes wrong: it allows a forced mate – $line." }
                    playedOut.materialDelta <= -2 -> {
                        motifs += Motif.LOSES_MATERIAL
                        "What goes wrong: after $line, $them wins ${lostText(playedOut.lostByPerspective) ?: materialWords(playedOut.materialDelta)}."
                    }
                    newlyHanging.isNotEmpty() -> {
                        motifs += Motif.HANGING
                        val h = newlyHanging.first()
                        "What goes wrong: the ${pn(h.piece)} on ${sqName(h.target)} is left without enough protection, and $them answers $line."
                    }
                    answerWhat != null -> "What goes wrong: $them replies ${reply.pvSan.first()}, which $answerWhat ($line)."
                    else -> "What goes wrong: $them's best answer is $line."
                }
            }
            // 2) Why the better move is better – by comparing where both lines lead.
            if (best != null && best.pvSan.isNotEmpty() && bestOut != null) {
                val bw = describeOrNull(before, best.first, best.firstSan, m.mover, m.phase, m.prevUci) ?: "is stronger"
                val reasons = Strategy.contrast(m.mover, bestEven ?: bestOut.final, playedEven)
                val because = when {
                    bestMate != null -> "it forces mate in $bestMate"
                    reasons.isNotEmpty() -> Strategy.joinReasons(reasons)
                    else -> null
                }
                why += "Better was ${best.pvSan.first()}: it $bw." +
                    (because?.let { " Compared with the game move, $it." } ?: "") +
                    (gapPct?.takeIf { it > 0 }?.let { " The difference is worth about $it% of winning chances." } ?: "")
                if (because == null) why += "Line: ${numbered(m.ply, best.pvSan, 6)}."
                runCatching { describe(before, best.first!!, best.pvSan.first(), m.mover, m.phase, m.prevUci).second }.getOrDefault(emptyList())
                    .filter { it in setOf(Motif.FORK, Motif.PIN, Motif.SKEWER, Motif.DISCOVERED, Motif.MATE) }.forEach { motifs += it }
            }
        } else if (!playedIsBest && best != null && best.pvSan.isNotEmpty() && bestOut != null) {
            // A decent move that wasn't the top choice: say what the top choice adds.
            val bw = describeOrNull(before, best.first, best.firstSan, m.mover, m.phase, m.prevUci) ?: "is stronger"
            val reasons = Strategy.contrast(m.mover, bestEven ?: bestOut.final, playedEven)
            why += "A sound move, but ${best.pvSan.first()} was slightly better: it $bw." +
                (if (reasons.isNotEmpty()) " Following the engine's line, ${Strategy.joinReasons(reasons)}." else "") +
                (gapPct?.takeIf { it > 0 }?.let { " The difference is only about $it% of winning chances." } ?: " The difference is small.")
        } else if (playedIsBest) {
            // Why the best move is best: compare with the engine's second choice.
            val second = m.second
            val gap = m.topTwoGap
            if (second != null && second.pvSan.isNotEmpty() && second.first != m.uci) {
                val h2 = minOf(8, playedLine.size, second.pvUci.size).coerceAtLeast(1)
                val pOut = Tactics.outcome(before, playedLine, m.mover, h2)
                val sOut = Tactics.outcome(before, second.pvUci, m.mover, h2)
                val reasons = Strategy.contrast(m.mover, pOut.final, sOut.final)
                val sw = describeOrNull(before, second.first, second.firstSan, m.mover, m.phase, m.prevUci)
                val alt = "${second.pvSan.first()}${sw?.let { " (which $it)" } ?: ""}"
                why += when {
                    gap != null && gap < 0.01 -> "Why it works: ${m.san} and $alt are about equally good – the position offers more than one sound plan."
                    reasons.isNotEmpty() -> "Why it's best: compared with the next option $alt, ${Strategy.joinReasons(reasons)}" +
                        (gap?.let { " – the alternative would cost about ${(it * 100).roundToInt()}% of winning chances." } ?: ".")
                    gap != null -> "Why it's best: the next option, $alt, would cost about ${(gap * 100).roundToInt()}% of winning chances."
                    else -> "Why it's best: no other move does as much here."
                }
            } else if (reply != null && reply.pvSan.isNotEmpty()) {
                why += "Why it's best: it is the engine's first choice; the expected continuation is ${numbered(m.ply + 1, reply.pvSan, 6)}."
            }
            if (onlyMove) { motifs += Motif.ONLY_MOVE; notes += "This was the only move that keeps the position – the next option was worse by ${pctText(m.topTwoGap ?: 0.0)} of a point." }
        }
        if (stillMating != null) why += "$me keeps a forced mate in $stillMating."

        // ---- OPPONENT ----
        if (reply != null && reply.first != null && reply.pvSan.isNotEmpty() && !m.san.endsWith("#")) {
            val desc = describeOrNull(after, reply.first, reply.firstSan, opp, m.phase, m.uci)
            val rOut = Tactics.outcome(after, reply.pvUci, opp, minOf(8, reply.pvUci.size))
            val rReasons = Strategy.contrast(opp, rOut.final, after)
            if (!(bad || dubious)) {
                opponent += "$them's best try: ${reply.pvSan.first()}${desc?.let { " – it $it" } ?: ""}." +
                    (if (rReasons.isNotEmpty()) " Over the next moves ${Strategy.joinReasons(rReasons)}." else "")
            } else if (rReasons.isNotEmpty()) {
                opponent += "What $them gains with ${reply.pvSan.first()}: ${Strategy.joinReasons(rReasons)}."
            }
            val loose = Tactics.hanging(after, m.mover).filter { Pos.value(it.piece) >= 3 }
            if (loose.isNotEmpty() && !(bad || dubious)) opponent += "Watch out: the ${pn(loose.first().piece)} on ${sqName(loose.first().target)} is loose."
        }
        newlyHanging.forEach { marks += Mark(it.target, MarkKind.HANGING) }

        // ---- NOTES ----
        if (winBefore != null && winAfter != null && stillMating == null && replyMate == null) {
            notes += if (abs(winAfter - winBefore) < 0.02) "$me's winning chances: ${pctText(winAfter)} (unchanged)."
            else "$me's winning chances: ${pctText(winBefore)} → ${pctText(winAfter)}."
        }
        if (m.timeTrouble) {
            motifs += Motif.TIME_TROUBLE
            m.clockAfterCs?.let { notes += "Played in time trouble, with ${it / 100}s left." }
        } else if (bad && m.moveTimeCs != null && m.moveTimeCs < 300 && m.phase != GamePhase.OPENING) {
            notes += "Played in ${String.format(Locale.US, "%.1f", m.moveTimeCs / 100.0)}s – a critical moment that deserved more thought."
        }

        val arrows = listOfNotNull(
            arrowOf(m.uci, ArrowKind.PLAYED),
            if (!playedIsBest) arrowOf(best?.first, ArrowKind.BEST) else null,
            arrowOf(reply?.first, ArrowKind.THREAT),
        )
        val structure = Strategy.structure(after, Color.WHITE, featAfter) + Strategy.structure(after, Color.BLACK, featAfter)
        val plans = Strategy.plans(after, featAfter, m.mover, m.esAfterWhite) + Strategy.plans(after, featAfter, opp, m.esAfterWhite)
        return MoveComment(
            ply = m.ply, symbol = symbolFor(m.label, onlyMove, sacrifice), headline = headline, tone = toneFor(m.label),
            whatItDoes = whatItDoes, why = why, opponent = opponent, notes = notes,
            motifs = motifs.distinct(), arrows = arrows, marks = marks,
            bestLine = best?.pvSan?.takeIf { it.isNotEmpty() }?.let { numbered(m.ply, it, 8) },
            replyLine = reply?.pvSan?.takeIf { it.isNotEmpty() }?.let { numbered(m.ply + 1, it, 8) },
            bestLineUci = best?.pvUci.orEmpty(), replyLineUci = reply?.pvUci.orEmpty(),
            moverWinBefore = winBefore, moverWinAfter = winAfter,
            picture = picture(after, featAfter, m.esAfterWhite),
            structure = structure.take(6),
            pieces = Strategy.pieceLines(after, featAfter),
            plans = plans,
            features = featAfter,
        )
    }
}
