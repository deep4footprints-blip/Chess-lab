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
    val body: List<String>,
    val ideas: List<String>,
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
    /** Strategic picture of the position after the move. */
    val picture: List<String>,
    val features: PositionFeatures,
)

object Commentary {
    private fun who(c: Color) = if (c == Color.WHITE) "White" else "Black"
    private fun pctText(x: Double) = "${(x * 100).roundToInt()}%"
    private fun sqName(i: Int) = Pos.name(i)
    private fun pn(c: Char) = Pos.pieceName(c)

    fun moveNo(ply: Int): String = if (ply % 2 == 1) "${(ply + 1) / 2}." else "${ply / 2}…"

    /** SAN line with move numbers, starting at [ply] (the ply number of the first move). */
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

    private fun isCapture(p: Pos, uci: String): Boolean {
        val from = Pos.index(uci.substring(0, 2)); val to = Pos.index(uci.substring(2, 4))
        return !p.isEmpty(to) || (p.at(from).lowercaseChar() == 'p' && Pos.file(from) != Pos.file(to))
    }

    /** Plain-language description of what a move does, e.g. "develops the knight and attacks the queen on d8". */
    fun describe(before: Pos, uci: String, san: String, mover: Color, phase: GamePhase, prevUci: String? = null): Pair<String, List<Motif>> {
        val motifs = ArrayList<Motif>()
        if (uci.length < 4) return "is played" to motifs
        val from = Pos.index(uci.substring(0, 2)); val to = Pos.index(uci.substring(2, 4))
        val piece = before.at(from)
        val type = piece.lowercaseChar()
        val after = before.play(uci) ?: return "is played" to motifs
        val parts = ArrayList<String>()
        if (san.startsWith("O-O")) {
            motifs += Motif.CASTLING
            parts += if (san.startsWith("O-O-O")) "castles queenside, bringing the king to safety and the rook to the centre" else "castles kingside, tucking the king away and connecting the rooks"
        } else {
            val target = before.at(to)
            when {
                target != ' ' && prevUci != null && prevUci.length >= 4 && prevUci.substring(2, 4) == uci.substring(2, 4) ->
                    parts += "recaptures on ${sqName(to)}"
                target != ' ' -> parts += "takes the ${pn(target)} on ${sqName(to)}"
                type == 'p' && Pos.file(from) != Pos.file(to) -> parts += "captures en passant"
            }
            if (uci.length >= 5) { parts += "promotes to a ${pn(uci[4])}"; motifs += Motif.PROMOTION }
            if (target == ' ' && !(type == 'p' && Pos.file(from) != Pos.file(to))) {
                val home = Features.relRank(from, mover) == 1
                when {
                    type in "nb" && home && phase == GamePhase.OPENING -> { parts += "develops the ${pn(piece)}"; motifs += Motif.DEVELOPMENT }
                    type == 'p' && sqName(to) in setOf("d4", "e4", "d5", "e5") -> { parts += "stakes a claim in the centre"; motifs += Motif.CENTER }
                    type == 'p' && after.attacks(to).any { after.at(it).lowercaseChar() == 'p' && after.colorAt(it) == mover.opposite() } ->
                        { parts += "strikes at the enemy pawn chain with a pawn break"; motifs += Motif.PAWN_STRUCTURE }
                    type == 'p' && from in Features.passedPawns(before, mover) -> { parts += "pushes the passed pawn closer to promotion"; motifs += Motif.PASSED_PAWN }
                    type == 'r' && (1..8).none { r -> after.at(Pos.sq(Pos.file(to), r)).let { it == (if (mover == Color.WHITE) 'P' else 'p') } } ->
                        { parts += "puts the rook on the open ${'a' + Pos.file(to)}-file"; motifs += Motif.OPEN_FILE }
                    type == 'k' && phase == GamePhase.ENDGAME -> parts += "activates the king, a fighting piece in the endgame"
                    type == 'k' -> { parts += "moves the king"; motifs += Motif.KING_SAFETY }
                    type == 'q' && phase == GamePhase.OPENING && before.count(mover, 'n') + before.count(mover, 'b') >= 3 &&
                        Features.relRank(from, mover) == 1 -> parts += "brings the queen out early"
                    Features.relRank(to, mover) < Features.relRank(from, mover) && before.attackers(from, mover.opposite()).isNotEmpty() ->
                        parts += "retreats the attacked ${pn(piece)} to ${sqName(to)}"
                    else -> parts += "moves the ${pn(piece)} to ${sqName(to)}"
                }
            }
            if (to in Features.of(after).of(mover).outposts && type == 'n') { parts += "lands on a strong outpost"; motifs += Motif.OUTPOST }
            val fork = Tactics.fork(after, to)
            if (fork != null) {
                motifs += Motif.FORK
                parts += "forks " + fork.take(3).joinToString(" and ") { "the ${pn(it.piece)} on ${sqName(it.target)}" }
            } else {
                Tactics.targetsOf(after, to).firstOrNull { it.piece.lowercaseChar() != 'k' }?.let { parts += "attacks the ${pn(it.piece)} on ${sqName(it.target)}" }
            }
            val newPins = Tactics.pins(after, mover).filter { it.pinner == to }
            newPins.firstOrNull()?.let { pin ->
                if (pin.skewer) { motifs += Motif.SKEWER; parts += "skewers the ${pn(after.at(pin.pinned))} and the ${pn(after.at(pin.behind))}" }
                else { motifs += Motif.PIN; parts += "pins the ${pn(after.at(pin.pinned))} on ${sqName(pin.pinned)} to the ${pn(after.at(pin.behind))}" }
            }
            val disc = Tactics.discovered(before, after, to, mover)
            if (disc.isNotEmpty()) { motifs += Motif.DISCOVERED; parts += "uncovers an attack on the ${pn(disc.first().piece)}" }
            if (type != 'k' && before.attackers(to, mover.opposite()).any { before.at(it).lowercaseChar() == type } && target == ' ' &&
                after.attackers(to, mover).isNotEmpty()
            ) { parts += "offers a trade"; motifs += Motif.TRADE }
        }
        if (san.endsWith("#")) { parts += "delivers checkmate"; motifs += Motif.MATE }
        else if (san.contains('+')) { parts += "gives check"; motifs += Motif.CHECK }
        return joinParts(parts) to motifs.distinct()
    }

    private fun joinParts(parts: List<String>): String = when (parts.size) {
        0 -> "is played"
        1 -> parts[0]
        2 -> "${parts[0]} and ${parts[1]}"
        else -> parts.dropLast(1).joinToString(", ") + " and " + parts.last()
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

    /** Short strategic picture of a position (2–5 sentences). */
    fun picture(p: Pos, f: PositionFeatures, esWhite: Double?): List<String> {
        val out = ArrayList<String>()
        val w = f.white; val b = f.black
        val diff = w.material - b.material
        val mat = when {
            diff == 0 && (w.rooks != b.rooks || w.minors != b.minors || w.queens != b.queens) -> "Material is level but unbalanced (${composition(w)} vs ${composition(b)})."
            diff == 0 -> "Material is level."
            else -> "${if (diff > 0) "White" else "Black"} is up ${materialWords(diff)}" +
                (if (w.rooks != b.rooks || w.minors != b.minors) " (${composition(w)} vs ${composition(b)})." else ".")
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
        for ((c, sf) in listOf(Color.WHITE to w, Color.BLACK to b)) {
            val notes = ArrayList<String>()
            if (sf.passed.isNotEmpty()) {
                val best = sf.passed.maxBy { Features.relRank(it, c) }
                notes += if (sf.passed.size == 1) "a passed pawn on ${sqName(best)}" else "${sf.passed.size} passed pawns (most advanced on ${sqName(best)})"
            }
            if (sf.isolated.isNotEmpty()) notes += "isolated pawn${if (sf.isolated.size > 1) "s" else ""} on ${sf.isolated.joinToString(", ") { sqName(it) }}"
            if (sf.doubled > 0) notes += "doubled pawns"
            if (sf.outposts.isNotEmpty()) notes += "a well-placed piece on ${sqName(sf.outposts.first())} that enemy pawns can't chase away"
            if (sf.bishopPair && !(if (c == Color.WHITE) b else w).bishopPair) notes += "the bishop pair"
            if (sf.rookOnSeventh) notes += "a rook on the seventh rank"
            if (notes.isNotEmpty()) out += "${who(c)} has ${joinParts(notes)}."
        }
        val mob = w.mobility - b.mobility
        val opening = w.undeveloped + b.undeveloped >= 4
        if (abs(mob) >= 8 && !opening) out += "${if (mob > 0) "White" else "Black"}'s pieces are more active (${maxOf(w.mobility, b.mobility)} vs ${minOf(w.mobility, b.mobility)} available moves)."
        val sp = w.space - b.space
        if (abs(sp) >= 6 && abs(mob) < 8 && !opening) out += "${if (sp > 0) "White" else "Black"} controls more space in the opponent's half."
        if (out.size == 1 && f.white.undeveloped + f.black.undeveloped > 0 && w.undeveloped != b.undeveloped) {
            val behind = if (w.undeveloped > b.undeveloped) "White" else "Black"
            out += "$behind is behind in development."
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

    fun comment(m: MoveFacts): MoveComment {
        val before = Pos.fromFen(m.fenBefore)
        val after = Pos.fromFen(m.fenAfter)
        val opp = m.mover.opposite()
        val me = who(m.mover)
        val them = who(opp)
        val featAfter = Features.of(after)
        val (what, motifs0) = describe(before, m.uci, m.san, m.mover, m.phase, m.prevUci)
        val motifs = motifs0.toMutableList()
        val body = ArrayList<String>()
        val ideas = ArrayList<String>()
        val marks = ArrayList<Mark>()

        val winBefore = m.esBeforeWhite?.let { if (m.mover == Color.WHITE) it else 1 - it }
        val winAfter = m.esAfterWhite?.let { if (m.mover == Color.WHITE) it else 1 - it }
        val playedIsBest = m.best?.first == m.uci || m.label == MoveLabel.BEST
        val onlyMove = playedIsBest && (m.topTwoGap ?: 0.0) >= 0.15
        val bad = m.label == MoveLabel.MISTAKE || m.label == MoveLabel.BLUNDER
        val dubious = m.label == MoveLabel.INACCURACY

        // Lines and their material consequences (mover's perspective).
        val playedLine = listOf(m.uci) + (m.reply?.pvUci.orEmpty())
        val playedOut = Tactics.outcome(before, playedLine, m.mover)
        val bestOut = m.best?.pvUci?.takeIf { it.isNotEmpty() }?.let { Tactics.outcome(before, it, m.mover) }
        val immediateGain = Pos.value(before.at(Pos.index(m.uci.substring(2, 4))))
        val sacrifice = playedIsBest && playedOut.materialDelta >= 0 && immediateGain == 0 &&
            Tactics.hanging(after, m.mover).any { it.target == Pos.index(m.uci.substring(2, 4)) && Pos.value(it.piece) >= 3 } &&
            (winAfter ?: 0.0) >= 0.5

        val newlyHanging = Tactics.hanging(after, m.mover).filter { h ->
            val wasThere = Tactics.hanging(before, m.mover).any { it.target == h.target }
            !wasThere && Pos.value(h.piece) >= 3
        }
        val replyMate = m.reply?.mateFor(opp)?.takeIf { it > 0 }
        val bestMate = m.best?.mateFor(m.mover)?.takeIf { it > 0 }
        val stillMating = m.reply?.mateFor(m.mover)?.takeIf { it > 0 }

        // Headline
        val headline: String = when {
            m.san.endsWith("#") -> "Checkmate! $me wins."
            replyMate != null && bad -> "Allows mate in $replyMate"
            bestMate != null && !playedIsBest && stillMating == null && (bad || dubious) -> "Misses mate in $bestMate"
            bad && playedOut.materialDelta <= -2 && (bestOut?.materialDelta ?: 0) - playedOut.materialDelta >= 2 ->
                "${if (m.label == MoveLabel.BLUNDER) "Blunder" else "Mistake"} – loses ${lostText(playedOut.lostByPerspective) ?: materialWords(playedOut.materialDelta)}"
            (bad || dubious) && bestOut != null && bestOut.materialDelta >= 2 && playedOut.materialDelta < bestOut.materialDelta - 1 ->
                "Misses a chance to win ${lostText(bestOut.lostByOpponent) ?: materialWords(bestOut.materialDelta)}"
            bad -> "${if (m.label == MoveLabel.BLUNDER) "Blunder" else "Mistake"} – ${them.lowercase()} gets a big chance"
            dubious -> "Inaccuracy – there was something better"
            sacrifice -> "Brilliant sacrifice!"
            onlyMove -> "Only move! Everything else ${if ((m.topTwoGap ?: 0.0) >= 0.3) "loses" else "spoils the position"}"
            playedIsBest && Motif.FORK in motifs -> "Best move – a fork!"
            playedIsBest && playedOut.materialDelta >= 2 -> "Best move – wins ${lostText(playedOut.lostByOpponent) ?: materialWords(playedOut.materialDelta)}"
            playedIsBest && Motif.CASTLING in motifs -> "Best move – castles"
            playedIsBest -> "Best move"
            m.label == MoveLabel.EXCELLENT -> "Excellent – practically as good as the best"
            m.label == MoveLabel.GOOD -> "Good move"
            else -> "Move played"
        }

        // 1) What the move does.
        body += "${moveNo(m.ply)} ${m.san} $what."

        // 2) Evaluation effect.
        if (winBefore != null && winAfter != null) {
            val delta = winAfter - winBefore
            body += when {
                stillMating != null -> "$me keeps a forced mate in $stillMating."
                replyMate != null -> "$them now has a forced mate in $replyMate."
                abs(delta) < 0.02 -> "$me's winning chances stay at ${pctText(winAfter)}."
                delta < 0 -> "$me's winning chances drop from ${pctText(winBefore)} to ${pctText(winAfter)}."
                else -> "$me's winning chances rise to ${pctText(winAfter)}."
            }
        }

        // 3) Why it is bad: the punishment.
        val reply = m.reply
        if ((bad || dubious) && reply != null && reply.pvSan.isNotEmpty()) {
            val line = numbered(m.ply + 1, reply.pvSan, 6)
            val answerWhat = reply.first?.let { u -> runCatching { describe(after, u, reply.pvSan.first(), opp, m.phase, m.uci).first }.getOrNull() }
            when {
                replyMate != null -> { body += "The problem: $line – a forced mate."; motifs += Motif.MATE_THREAT }
                playedOut.materialDelta <= -2 -> {
                    body += "The problem: after $line, $them wins ${lostText(playedOut.lostByPerspective) ?: materialWords(playedOut.materialDelta)}."
                    motifs += Motif.LOSES_MATERIAL
                }
                newlyHanging.isNotEmpty() -> {
                    val h = newlyHanging.first()
                    body += "This leaves the ${pn(h.piece)} on ${sqName(h.target)} insufficiently protected. $them answers $line."
                    motifs += Motif.HANGING
                }
                answerWhat != null -> body += "$them's best answer is ${reply.pvSan.first()}, which $answerWhat ($line)."
                else -> body += "$them's best answer: $line."
            }
        }
        newlyHanging.forEach { marks += Mark(it.target, MarkKind.HANGING) }
        if (newlyHanging.isNotEmpty() && (bad || dubious)) motifs += Motif.HANGING

        // 4) What was better.
        val best = m.best
        if (!playedIsBest && best != null && best.first != null && best.pvSan.isNotEmpty()) {
            val (bestWhat, bestMotifs) = runCatching { describe(before, best.first!!, best.pvSan.first(), m.mover, m.phase, m.prevUci) }.getOrDefault("is stronger" to emptyList())
            val line = numbered(m.ply, best.pvSan, 6)
            val gain = when {
                bestMate != null -> " – it forces mate in $bestMate"
                bestOut != null && bestOut.materialDelta >= 2 -> " – it wins ${lostText(bestOut.lostByOpponent) ?: materialWords(bestOut.materialDelta)}"
                else -> ""
            }
            body += if (bad || dubious) "Better was ${best.pvSan.first()}, which $bestWhat$gain. Line: $line."
            else "The engine's top choice was ${best.pvSan.first()} ($bestWhat), but the difference is small."
            if (bad || dubious) bestMotifs.filter { it in setOf(Motif.FORK, Motif.PIN, Motif.SKEWER, Motif.DISCOVERED, Motif.MATE) }.forEach { motifs += it }
        } else if (playedIsBest && reply != null && reply.pvSan.isNotEmpty() && !m.san.endsWith("#")) {
            body += "Expected continuation: ${numbered(m.ply + 1, reply.pvSan, 6)}."
        }

        if (onlyMove) { motifs += Motif.ONLY_MOVE; body += "This was the only move that keeps the position – the next best option was worse by ${pctText(m.topTwoGap ?: 0.0)} of a point." }
        if (m.timeTrouble) {
            motifs += Motif.TIME_TROUBLE
            m.clockAfterCs?.let { body += "Played in time trouble, with ${it / 100}s left." }
        } else if (bad && m.moveTimeCs != null && m.moveTimeCs < 300 && m.phase != GamePhase.OPENING) {
            body += "Played in ${String.format(Locale.US, "%.1f", m.moveTimeCs / 100.0)}s – a critical moment that deserved more thought."
        }

        // Ideas: plans in plain language.
        if (reply != null && reply.first != null && reply.pvSan.isNotEmpty() && !m.san.endsWith("#")) {
            val threat = runCatching { describe(after, reply.first!!, reply.pvSan.first(), opp, m.phase, m.uci).first }.getOrNull()
            if (threat != null) ideas += "$them's idea: ${reply.pvSan.first()} – $threat."
        }
        val bestPlan = best?.pvSan?.filterIndexed { i, _ -> i % 2 == 0 }?.take(3)
        if (!playedIsBest && !bestPlan.isNullOrEmpty() && bestPlan.size >= 2) ideas += "$me's better plan: ${bestPlan.joinToString(" → ")}."
        ideas += strategicIdeas(after, featAfter, m.mover, m.ply)

        val arrows = listOfNotNull(
            arrowOf(m.uci, ArrowKind.PLAYED),
            if (!playedIsBest) arrowOf(best?.first, ArrowKind.BEST) else null,
            arrowOf(reply?.first, ArrowKind.THREAT),
        )
        val esAfter = m.esAfterWhite
        return MoveComment(
            ply = m.ply, symbol = symbolFor(m.label, onlyMove, sacrifice), headline = headline, tone = toneFor(m.label),
            body = body, ideas = ideas.distinct().take(5), motifs = motifs.distinct(), arrows = arrows, marks = marks,
            bestLine = best?.pvSan?.takeIf { it.isNotEmpty() }?.let { numbered(m.ply, it, 8) },
            replyLine = reply?.pvSan?.takeIf { it.isNotEmpty() }?.let { numbered(m.ply + 1, it, 8) },
            bestLineUci = best?.pvUci.orEmpty(), replyLineUci = reply?.pvUci.orEmpty(),
            moverWinBefore = winBefore, moverWinAfter = winAfter,
            picture = picture(after, featAfter, esAfter), features = featAfter,
        )
    }

    /** Simple plans suggested by the structure, written for the side that just moved and its opponent. */
    fun strategicIdeas(p: Pos, f: PositionFeatures, mover: Color, ply: Int = 40): List<String> {
        val out = ArrayList<String>()
        for (c in listOf(mover, mover.opposite())) {
            val mine = f.of(c); val theirs = f.of(c.opposite())
            val name = who(c)
            if (mine.passed.isNotEmpty()) {
                val adv = mine.passed.maxBy { Features.relRank(it, c) }
                if (Features.relRank(adv, c) >= 5) out += "$name: push the passed pawn on ${sqName(adv)} – it ties down enemy pieces."
            }
            if (theirs.isolated.isNotEmpty() && f.queensOn) out += "$name: pile up on the isolated pawn on ${sqName(theirs.isolated.first())}."
            if (theirs.kingSafety < 45 && f.queensOn) out += "$name: the enemy king is airy – bring more pieces into the attack."
            if (ply >= 14 && mine.undeveloped >= 2 && mine.undeveloped > theirs.undeveloped && p.count(c, 'q') > 0 && !mine.castled) {
                out += "$name: finish development and castle before starting operations."
            }
            if (mine.rooksOnOpenFiles == 0 && mine.rooks > 0) {
                val openFile = (0..7).firstOrNull { file -> (1..8).none { r -> p.at(Pos.sq(file, r)).lowercaseChar() == 'p' } }
                if (openFile != null) out += "$name: a rook belongs on the open ${'a' + openFile}-file."
            }
        }
        return out.take(3)
    }
}
