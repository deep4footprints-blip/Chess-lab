package app.chesslab.insight

import app.chesslab.chess.End
import app.chesslab.chess.P
import app.chesslab.chess.Position
import app.chesslab.engine.Engine
import app.chesslab.engine.Score
import app.chesslab.lichess.Game
import app.chesslab.review.Reviewer
import app.chesslab.review.Why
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
    fun rank(g: Game, scores: List<Score>): List<Int> {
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
        return offered.sortedByDescending { it.second }.map { it.first }
    }

    /** The best of [rank], spread over the game, leaving out positions that a capture, a check or a threat decides. */
    suspend fun stops(g: Game, scores: List<Score>, engine: Engine, ms: Int = 150): List<Int> {
        val out = ArrayList<Int>(); var looks = 0
        for (i in rank(g, scores)) {
            if (out.size == MOST || looks == 24) break; if (out.any { abs(it - i) < 9 }) continue
            looks++; if (quiet(g.positions[i], engine, ms)) out += i
        }
        return out.sorted()
    }

    private suspend fun quiet(p: Position, engine: Engine, ms: Int): Boolean {
        val l = engine.lines(p, 1, ms, emptyList()).firstOrNull() ?: return false; val m = l.moves[0]
        if (p.isCapture(m) || p.play(m).inCheck || l.score.mate != null || Why.haul(p, l.moves, p.white).net >= 2) return false
        val t = p.pass()?.let { engine.lines(it, 1, ms, emptyList()).firstOrNull() } ?: return true
        return (t.score.value - l.score.value) * (if (p.white) -1 else 1) < 1.8
    }

    /** The weak points a good answer should contain. */
    fun targets(x: Insight): List<Weak> = (x.weak.values.flatten()).filter { it.weight >= .65 }.sortedByDescending { it.weight }.take(4)

    fun asks(x: Insight, white: Boolean): List<Ask> = Ask.entries.filter { q ->
        when (q) {
            Ask.VERDICT -> true
            Ask.WEAK -> targets(x).isNotEmpty()
            Ask.PIECE -> x.worst[white] != null
            Ask.PLAN -> x.tactic == null && plan(x, white)?.proven == true && wrong(x, q, white, 0).size == 2
            Ask.DEFENCE -> x.tactic == null && defence(x, white)?.proven == true && wrong(x, q, white, 0).size == 2
        }
    }

    fun plan(x: Insight, w: Boolean) = x.plans[w].orEmpty().firstOrNull { it.attack }
    fun defence(x: Insight, w: Boolean) = x.plans[!w].orEmpty().firstOrNull { !it.attack }

    /** The right plan among two that sound reasonable and that strong play avoids here. */
    fun options(x: Insight, q: Ask, white: Boolean, seed: Int): List<String> {
        val right = (if (q == Ask.PLAN) plan(x, white) else defence(x, white))?.name ?: return emptyList()
        return (wrong(x, q, white, seed).map { it.name } + right).let { o -> List(o.size) { o[(it + seed) % o.size] } }
    }

    /** The two most tempting wrong answers, no more than one pawn break among them. */
    private fun wrong(x: Insight, q: Ask, white: Boolean, seed: Int): List<Foil> {
        val f = x.foils.filter { it.white == (if (q == Ask.PLAN) white else !white) && it.attack == (q == Ask.PLAN) }; val (breaks, rest) = f.partition { " at once with " in it.name }
        val first = breaks.drop(if (breaks.isEmpty()) 0 else seed % breaks.size).take(1); val sq = first.firstOrNull()?.name?.takeLast(2)
        return (first + rest.filter { sq == null || sq !in it.name }).take(2) // not the same break twice
    }

    /** What is wrong with the answer that was picked. */
    fun because(x: Insight, q: Ask, white: Boolean, choice: String?): String? = x.foils.firstOrNull { it.white == (if (q == Ask.PLAN) white else !white) && it.attack == (q == Ask.PLAN) && it.name == choice }?.why

    fun judge(x: Insight, q: Ask, white: Boolean, level: Int? = null, marks: Set<Int> = emptySet(), choice: String? = null): Answer = when (q) {
        Ask.VERDICT -> Answer(level in x.fair, level = level)
        Ask.WEAK -> { val t = targets(x).map { it.sq }.toSet(); val known = x.weak.values.flatten().map { it.sq }.toSet(); val hit = marks.count { it in t }; val off = marks.count { it !in known }; Answer(hit * 2 >= t.size && off <= 1, marks = marks) }
        Ask.PIECE -> Answer(marks.any { it in x.lazy[white].orEmpty() }, marks = marks)
        Ask.PLAN -> Answer(choice == plan(x, white)?.name, choice = choice)
        Ask.DEFENCE -> Answer(choice == defence(x, white)?.name, choice = choice)
    }
}
