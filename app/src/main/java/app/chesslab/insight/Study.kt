package app.chesslab.insight

import app.chesslab.chess.End
import app.chesslab.chess.P
import app.chesslab.engine.Score
import app.chesslab.lichess.Game
import app.chesslab.review.Reviewer
import kotlin.math.abs

/** The questions of the exercise, in the order a strong player goes through a position. */
enum class Ask(val skill: String) { VERDICT("Who is better"), WEAK("Weak points"), PIECE("Worst piece"), PLAN("The plan"), DEFENCE("The defence") }

/** How a question was answered. [right] is what the scorebook counts. */
data class Answer(val right: Boolean, val level: Int? = null, val marks: Set<Int> = emptySet(), val choice: String? = null)

/** One position being studied. [at] runs past the last question when only the full reading is left. */
data class Study(
    val stops: List<Int>, val at: Int, val insight: Insight? = null, val failed: Boolean = false, val asks: List<Ask> = emptyList(), val step: Int = 0,
    val marks: Set<Int> = emptySet(), val answer: Answer? = null, /** By stop, then by question. */ val results: Map<Int, Map<Ask, Boolean>> = emptyMap(),
    /** What the reader wants to see on the board. */ val focus: Focus? = null, val over: Boolean = false,
) {
    val ply get() = stops[at]
    val ask: Ask? get() = asks.getOrNull(step)
}

data class Focus(val id: String, val squares: List<Int>, val arrows: List<app.chesslab.chess.Move>)

object Studies {
    const val MOST = 4

    /**
     * Quiet positions where the character of the game has just changed: the structure is new, the queens have
     * gone, the opening or the middlegame is over, or the player is about to go wrong without losing anything at once.
     */
    fun stops(g: Game, scores: List<Score>): List<Int> {
        val n = g.moves.size; val seen = HashMap<Int, Anatomy>(); fun a(i: Int) = seen.getOrPut(i) { Anatomy(g.positions[i]) }
        val names = HashMap<Int, String?>(); fun name(i: Int) = names.getOrPut(i) { Structures.of(a(i))?.name }
        val offered = ArrayList<Pair<Int, Double>>()
        for (i in 12 until n - 3) {
            val p = g.positions[i]; if (p.end != End.NONE || p.inCheck || p.legalMoves.size < 5) continue
            val s = scores.getOrNull(i) ?: continue; if (s.mate != null || abs(s.cp ?: 0) > 260) continue
            if (g.positions[i - 1].isCapture(g.moves[i - 1]) && !(i > 1 && g.positions[i - 2].isCapture(g.moves[i - 2]))) continue // something is still to be taken back
            val next = scores.getOrNull(i + 1) ?: s; val drop = Reviewer.win(s, p.white) - Reviewer.win(next, p.white)
            var v = .3
            if (name(i) != null) v += .5
            if (i > 2 && name(i) != name(i - 3)) v += 1.0
            if ((i - 3 until i).any { k -> k >= 0 && abs(g.positions[k][g.moves[k].to]) == P }) v += .5
            val now = a(i); val old = a(i - 4)
            if (old.queensOn && !now.queensOn) v += 1.0
            if (now.endgame && !old.endgame) v += 1.3
            if (!now.opening && old.opening) v += 1.2
            if (drop in 4.0..14.0) v += .7 else if (drop > 20) v -= 1.0 // a tactic, which the other guide covers
            offered += i to v
        }
        val out = ArrayList<Int>()
        for ((i, _) in offered.sortedByDescending { it.second }) { if (out.none { abs(it - i) < 9 }) out += i; if (out.size == MOST) break }
        return out.sorted()
    }

    /** The weak points a good answer should contain. */
    fun targets(x: Insight): List<Weak> = (x.weak.values.flatten()).filter { it.weight >= .65 }.sortedByDescending { it.weight }.take(4)

    fun asks(x: Insight, white: Boolean): List<Ask> = Ask.entries.filter { q ->
        when (q) {
            Ask.VERDICT -> true
            Ask.WEAK -> targets(x).isNotEmpty()
            Ask.PIECE -> x.worst[white] != null
            Ask.PLAN -> x.tactic == null && plan(x, white)?.proven == true && x.foils[white].orEmpty().size >= 2
            Ask.DEFENCE -> x.tactic == null && defence(x, white)?.proven == true && x.foils[!white].orEmpty().size >= 2
        }
    }

    fun plan(x: Insight, w: Boolean) = x.plans[w].orEmpty().firstOrNull { it.attack }
    fun defence(x: Insight, w: Boolean) = x.plans[!w].orEmpty().firstOrNull { !it.attack }

    /** The right plan among two that sound reasonable and that strong play avoids here. */
    fun options(x: Insight, q: Ask, white: Boolean, seed: Int): List<String> {
        val right = (if (q == Ask.PLAN) plan(x, white) else defence(x, white))?.name ?: return emptyList()
        val wrong = x.foils[if (q == Ask.PLAN) white else !white].orEmpty().let { f -> List(f.size) { f[(it + seed) % f.size] } }.take(2)
        return (wrong + right).let { o -> List(o.size) { o[(it + seed) % o.size] } }
    }

    fun judge(x: Insight, q: Ask, white: Boolean, level: Int? = null, marks: Set<Int> = emptySet(), choice: String? = null): Answer = when (q) {
        Ask.VERDICT -> Answer(level in x.fair, level = level)
        Ask.WEAK -> { val t = targets(x).map { it.sq }.toSet(); val known = x.weak.values.flatten().map { it.sq }.toSet(); val hit = marks.count { it in t }; val off = marks.count { it !in known }; Answer(hit * 2 >= t.size && off <= 1, marks = marks) }
        Ask.PIECE -> Answer(marks.any { it in x.lazy[white].orEmpty() }, marks = marks)
        Ask.PLAN -> Answer(choice == plan(x, white)?.name, choice = choice)
        Ask.DEFENCE -> Answer(choice == defence(x, white)?.name, choice = choice)
    }
}
