package app.chesslab.insight

import app.chesslab.domain.Color
import app.chesslab.domain.GamePhase
import app.chesslab.domain.MoveLabel
import java.util.Locale
import kotlin.math.roundToInt

data class GameMeta(
    val white: String,
    val black: String,
    val whiteRating: Int?,
    val blackRating: Int?,
    /** "1-0", "0-1", "1/2-1/2", "*" */
    val result: String,
    /** Lichess-style status: mate, resign, outoftime, draw, stalemate, … */
    val termination: String,
    val opening: String?,
    val eco: String?,
    val speed: String,
)

data class SideSummary(
    val color: Color,
    val name: String,
    val moves: Int,
    val accuracy: Double?,
    val avgLoss: Double?,
    val counts: Map<MoveLabel, Int>,
    val phaseAccuracy: Map<GamePhase, Double>,
    val bestStreak: Int,
    val bestStreakFromPly: Int?,
    val peakWin: Double?,
)

data class TurningPoint(val ply: Int, val san: String, val mover: Color, val swing: Double, val headline: String, val symbol: String)

data class PhaseStory(val phase: GamePhase, val fromPly: Int, val toPly: Int, val text: String, val whiteAcc: Double?, val blackAcc: Double?)

data class GameStory(
    val title: String,
    val overview: List<String>,
    val white: SideSummary,
    val black: SideSummary,
    val phases: List<PhaseStory>,
    val turningPoints: List<TurningPoint>,
    val lessons: Map<Color, List<String>>,
    val themes: List<Pair<Motif, Int>>,
    val analysedMoves: Int,
    val totalMoves: Int,
)

data class GameReport(val story: GameStory, val comments: Map<Int, MoveComment>)

object Story {
    private fun who(c: Color, m: GameMeta) = if (c == Color.WHITE) m.white else m.black
    private fun side(c: Color) = if (c == Color.WHITE) "White" else "Black"
    private fun pct(x: Double) = "${(x * 100).roundToInt()}%"
    private fun f0(x: Double) = String.format(Locale.US, "%.0f", x)
    private fun moveRef(ply: Int, san: String) = "${Commentary.moveNo(ply)}$san"

    fun build(meta: GameMeta, facts: List<MoveFacts>, totalMoves: Int): GameReport {
        // Annotate in order, carrying game context (theory, structure, piece moves) forward.
        // One odd position must never take the whole report down.
        val comments = LinkedHashMap<Int, MoveComment>()
        var ctx = AnnotationContext()
        for (f in facts) {
            runCatching { Commentary.comment(f, ctx) }.getOrNull()?.let { c ->
                comments[f.ply] = c
                val out = f.book != null && !f.book.inBook && ctx.outOfBookPly == null
                ctx = ctx.copy(
                    outOfBookPly = if (out) f.ply else ctx.outOfBookPly,
                    previousStructure = c.structureName ?: ctx.previousStructure,
                    movedSquares = ctx.movedSquares + runCatching { Pos.index(f.uci.substring(2, 4)) }.getOrDefault(-1),
                    usedPrinciples = ctx.usedPrinciples + listOfNotNull(c.principleId),
                    lastOpeningName = f.book?.openingName ?: ctx.lastOpeningName,
                )
            }
        }
        val analysed = facts.filter { it.label != null }
        val white = summary(Color.WHITE, meta, analysed, facts)
        val black = summary(Color.BLACK, meta, analysed, facts)

        val tps = analysed.filter { (it.lossEs ?: 0.0) >= 0.08 }
            .sortedByDescending { it.lossEs }.take(5).sortedBy { it.ply }
            .map { f ->
                val c = comments[f.ply]
                TurningPoint(f.ply, f.san, f.mover, f.lossEs ?: 0.0, c?.headline ?: (f.label?.display ?: "Error"), c?.symbol ?: "?")
            }

        val overview = ArrayList<String>()
        val ratings = { r: Int? -> r?.let { " ($it)" } ?: "" }
        overview += "${meta.white}${ratings(meta.whiteRating)} vs ${meta.black}${ratings(meta.blackRating)}" +
            (meta.opening?.let { " · $it" } ?: "") + " · ${meta.speed}"
        overview += resultSentence(meta)
        if (white.accuracy != null && black.accuracy != null) {
            overview += "Accuracy: ${meta.white} ${f0(white.accuracy)}, ${meta.black} ${f0(black.accuracy)}."
        }
        val esSeries = facts.mapNotNull { it.esAfterWhite }
        if (esSeries.size >= 6) {
            var swings = 0
            var state = 0
            for (e in esSeries) {
                val s = if (e > 0.65) 1 else if (e < 0.35) -1 else 0
                if (s != 0 && state != 0 && s != state) swings++
                if (s != 0) state = s
            }
            val avg = esSeries.average()
            overview += when {
                swings >= 2 -> "A see-saw game: the advantage changed hands $swings times."
                swings == 1 -> "The advantage changed hands once."
                avg > 0.62 -> "White was in control for most of the game."
                avg < 0.38 -> "Black was in control for most of the game."
                else -> "A balanced game for long stretches."
            }
        }
        tps.maxByOrNull { it.swing }?.let { d ->
            overview += "The decisive moment: ${moveRef(d.ply, d.san)} by ${who(d.mover, meta)} – ${d.headline.replaceFirstChar { it.lowercase() }}."
        }

        val phases = GamePhase.values().mapNotNull { ph ->
            val inPhase = facts.filter { it.phase == ph }
            if (inPhase.isEmpty()) return@mapNotNull null
            val first = inPhase.first(); val last = inPhase.last()
            val wa = inPhase.filter { it.mover == Color.WHITE }.mapNotNull { it.accuracy }.takeIf { it.isNotEmpty() }?.average()
            val ba = inPhase.filter { it.mover == Color.BLACK }.mapNotNull { it.accuracy }.takeIf { it.isNotEmpty() }?.average()
            val sb = StringBuilder()
            val endEs = last.esAfterWhite
            val startEs = first.esBeforeWhite
            if (startEs != null && endEs != null) {
                val shift = endEs - startEs
                sb.append(
                    when {
                        kotlin.math.abs(shift) < 0.06 -> "Neither side gained much; at the end of this phase ${Commentary.evalWords(endEs)}."
                        shift > 0 -> "White gained ground; by the end of this phase ${Commentary.evalWords(endEs)}."
                        else -> "Black gained ground; by the end of this phase ${Commentary.evalWords(endEs)}."
                    },
                )
            }
            val worst = inPhase.filter { (it.lossEs ?: 0.0) >= 0.04 }.maxByOrNull { it.lossEs ?: 0.0 }
            if (worst != null) sb.append(" Main error: ${moveRef(worst.ply, worst.san)} (${worst.label?.display?.lowercase()}).")
            else if (inPhase.any { it.label != null }) sb.append(" Both sides played this phase without serious errors.")
            PhaseStory(ph, first.ply, last.ply, sb.toString().trim(), wa, ba)
        }

        val lessons = mapOf(Color.WHITE to lessons(Color.WHITE, meta, analysed, comments, white), Color.BLACK to lessons(Color.BLACK, meta, analysed, comments, black))
        val themes = comments.values.flatMap { it.motifs }
            .filter { it !in setOf(Motif.CHECK, Motif.DEVELOPMENT, Motif.TIME_TROUBLE) }
            .groupingBy { it }.eachCount().toList().sortedByDescending { it.second }.take(6)

        val title = when {
            tps.isEmpty() && analysed.isNotEmpty() -> "A clean game without major errors"
            meta.result == "1-0" || meta.result == "0-1" -> {
                val winner = if (meta.result == "1-0") Color.WHITE else Color.BLACK
                val decided = tps.lastOrNull { it.mover != winner }
                if (decided != null) "${who(winner, meta)} wins after ${moveRef(decided.ply, decided.san)}" else "${who(winner, meta)} wins"
            }
            meta.result == "1/2-1/2" -> "A hard-fought draw"
            else -> "Game report"
        }
        return GameReport(
            GameStory(title, overview, white, black, phases, tps, lessons, themes, analysed.size, totalMoves),
            comments,
        )
    }

    private fun resultSentence(m: GameMeta): String {
        val how = when (m.termination) {
            "mate" -> "by checkmate"
            "resign" -> "by resignation"
            "outoftime" -> "on time"
            "timeout" -> "after the opponent left"
            "stalemate" -> "by stalemate"
            "draw" -> "by agreement or rule"
            else -> ""
        }
        return when (m.result) {
            "1-0" -> "${m.white} won $how.".replace("  ", " ").replace(" .", ".")
            "0-1" -> "${m.black} won $how.".replace("  ", " ").replace(" .", ".")
            "1/2-1/2" -> "The game was drawn${if (how.isNotEmpty() && m.termination != "draw") " $how" else ""}."
            else -> "The game is unfinished."
        }
    }

    private fun summary(c: Color, meta: GameMeta, analysed: List<MoveFacts>, all: List<MoveFacts>): SideSummary {
        val mine = analysed.filter { it.mover == c }
        val acc = mine.mapNotNull { it.accuracy }
        var streak = 0; var best = 0; var bestStart: Int? = null; var start = 0
        for (f in mine) {
            val good = f.label == MoveLabel.BEST || f.label == MoveLabel.EXCELLENT || f.label == MoveLabel.GOOD
            if (good) { if (streak == 0) start = f.ply; streak++; if (streak > best) { best = streak; bestStart = start } } else streak = 0
        }
        val peak = all.mapNotNull { it.esAfterWhite }.map { if (c == Color.WHITE) it else 1 - it }.maxOrNull()
        return SideSummary(
            color = c, name = who(c, meta), moves = all.count { it.mover == c },
            accuracy = acc.takeIf { it.isNotEmpty() }?.average(),
            avgLoss = mine.mapNotNull { it.lossEs }.takeIf { it.isNotEmpty() }?.average(),
            counts = MoveLabel.values().associateWith { l -> mine.count { it.label == l } },
            phaseAccuracy = GamePhase.values().mapNotNull { ph ->
                mine.filter { it.phase == ph }.mapNotNull { it.accuracy }.takeIf { it.isNotEmpty() }?.let { ph to it.average() }
            }.toMap(),
            bestStreak = best, bestStreakFromPly = bestStart, peakWin = peak,
        )
    }

    private fun lessons(c: Color, meta: GameMeta, analysed: List<MoveFacts>, comments: Map<Int, MoveComment>, s: SideSummary): List<String> {
        val out = ArrayList<String>()
        val name = who(c, meta)
        val errors = analysed.filter { it.mover == c && (it.label == MoveLabel.MISTAKE || it.label == MoveLabel.BLUNDER) }
        fun refs(l: List<MoveFacts>) = l.take(4).joinToString(", ") { moveRef(it.ply, it.san) }

        val hanging = errors.filter { e -> comments[e.ply]?.motifs?.let { Motif.HANGING in it || Motif.LOSES_MATERIAL in it } == true }
        if (hanging.isNotEmpty()) out += "Blunder-check: ${refs(hanging)} left material to be won. Before every move ask: \"What does my opponent attack after this move?\""
        val mates = errors.filter { e -> comments[e.ply]?.headline?.startsWith("Overlooks a mating") == true }
        if (mates.isNotEmpty()) out += "King safety: ${refs(mates)} allowed a forced mate. When the opponent has pieces near your king, look at every check they have first."
        val missed = analysed.filter { it.mover == c && (it.lossEs ?: 0.0) >= 0.04 }.filter { e ->
            comments[e.ply]?.headline?.startsWith("Misses") == true
        }
        if (missed.isNotEmpty()) out += "Tactics: on ${refs(missed)} there was a winning shot. Scan forcing moves – checks, captures, threats – before quiet moves."
        val tt = errors.filter { it.timeTrouble }
        if (tt.isNotEmpty()) out += "Clock: ${tt.size} of ${errors.size} serious errors came in time trouble. Spend less time early so you have it for critical moments."
        val opening = analysed.filter { it.mover == c && it.phase == GamePhase.OPENING && (it.lossEs ?: 0.0) >= 0.04 }
        if (opening.isNotEmpty()) out += "Opening: ${refs(opening)} gave away the opening advantage – worth reviewing this line${meta.opening?.let { " ($it)" } ?: ""}."
        val won = (meta.result == "1-0" && c == Color.WHITE) || (meta.result == "0-1" && c == Color.BLACK)
        if ((s.peakWin ?: 0.0) >= 0.85 && !won && meta.result != "*") out += "Conversion: $name reached a winning position but did not win. When ahead, simplify, trade pieces and remove the opponent's counterplay."
        if (s.bestStreak >= 8 && s.bestStreakFromPly != null) out += "Strength: ${s.bestStreak} accurate moves in a row from move ${(s.bestStreakFromPly + 1) / 2} – solid, consistent play."
        if ((s.accuracy ?: 0.0) >= 90 && errors.isEmpty()) out += "Strength: very accurate overall – no mistakes or blunders."
        if (out.isEmpty() && analysed.any { it.mover == c }) out += "No recurring problem stood out for $name in this game."
        return out
    }
}
