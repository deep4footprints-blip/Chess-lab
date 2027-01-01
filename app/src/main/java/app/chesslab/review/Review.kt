package app.chesslab.review

import app.chesslab.chess.End
import app.chesslab.chess.Move
import app.chesslab.chess.Position
import app.chesslab.engine.Engine
import app.chesslab.engine.Line
import app.chesslab.engine.Score
import app.chesslab.human.Odds
import app.chesslab.human.percents
import app.chesslab.lichess.Game
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sqrt

/** Why a moment is worth stopping at. */
enum class Turn { BLUNDER, MISTAKE, FOUND }

/** A critical moment: the position before move [ply] of the game. */
data class Moment(
    val ply: Int, val turn: Turn, val best: Line, val others: List<Line>,
    /** The game move with its best continuation. The same as [best] when the player found it. */
    val played: Line,
    /** What the opponent would have done with a free move, if the engine was asked. */
    val threat: Line?,
    /** Share of the point the mover's choice cost, 0 to 100. */
    val cost: Double,
)

data class SideStats(
    val accuracy: Int?, val best: Int, val moves: Int, val inaccuracies: Int, val mistakes: Int, val blunders: Int,
    /** Hundredths of a second, when Lichess recorded clocks. */
    val average: Int?, val longest: Int?, val longestPly: Int?,
)

data class Review(val scores: List<Score>, val bests: List<Move?>, val moments: List<Moment>, val white: SideStats, val black: SideStats)

/**
 * Finds the moments that decided a game. The engine is the referee here: it says which move was right.
 * The win chances shown to the user still come from the human network.
 */
class Reviewer(private val engine: Engine, private val quick: Int = 150, private val deep: Int = 700) {

    /** [progress] runs from 0 to 1. Null if the engine could not run. */
    suspend fun review(g: Game, progress: (Float) -> Unit): Review? {
        val n = g.moves.size; val first = ArrayList<List<Line>>()
        for (i in 0..n) {
            val p = g.positions[i]
            first += if (p.end != End.NONE) emptyList() else engine.lines(p, 2, quick, emptyList()).ifEmpty { return null }
            progress(.6f * (i + 1) / (n + 1))
        }
        val scores = List(n + 1) { i -> first[i].firstOrNull()?.score ?: ended(g.positions[i]) }
        val picks = pick(g, first, scores); val moments = ArrayList<Moment>()
        for ((k, c) in picks.withIndex()) { look(g, c, scores)?.let { moments += it }; progress(.6f + .4f * (k + 1) / picks.size) }
        progress(1f)
        return build(g, scores, first.map { it.firstOrNull()?.moves?.firstOrNull() }, moments)
    }

    /** A longer look at one candidate. Drops it if the closer look says it was nothing after all. */
    private suspend fun look(g: Game, i: Int, scores: List<Score>): Moment? {
        val p = g.positions[i]; val w = p.white; val m = g.moves[i]
        val top = engine.lines(p, 3, deep, emptyList()).ifEmpty { return null }
        val best = top[0]; val played = top.firstOrNull { it.moves[0] == m } ?: engine.lines(p, 1, deep / 2, listOf(m)).firstOrNull() ?: return null
        val cost = win(best.score, w) - win(played.score, w)
        val threat = p.pass()?.let { engine.lines(it, 1, deep / 3, emptyList()).firstOrNull() }
        val turn = when {
            best.moves[0] == m -> if (top.size > 1 && win(best.score, w) - win(top[1].score, w) >= 12) Turn.FOUND else return null
            cost >= 15 -> Turn.BLUNDER
            cost >= 7 -> Turn.MISTAKE
            else -> return null
        }
        return Moment(i, turn, best, top.drop(1).filter { it.moves[0] != m || turn == Turn.FOUND }, played, threat, cost.coerceAtLeast(0.0))
    }

    /** The engine's opinion of a guess: its own line for it. */
    suspend fun judge(p: Position, m: Move): Line? = engine.lines(p, 1, deep / 2, listOf(m)).firstOrNull()

    companion object {
        const val MOST = 8

        private fun ended(p: Position): Score = if (p.end == End.CHECKMATE) Score(null, if (p.white) -1 else 1) else Score(0, null)

        /** Winning chances in percent for one side, by Lichess's published curve. Used to rank and grade moves, never shown as odds. */
        fun win(s: Score, white: Boolean): Double {
            val cp = (s.mate?.let { if (it > 0) 1000 else -1000 } ?: (s.cp ?: 0)).coerceIn(-1000, 1000) * if (white) 1 else -1
            return 100 / (1 + exp(-.00368208 * cp))
        }

        private fun cost(g: Game, s: List<Score>, i: Int): Double { val w = g.positions[i].white; return (win(s[i], w) - win(s[i + 1], w)).coerceAtLeast(0.0) }

        /** The plies worth a closer look: the costliest moves of both sides, plus up to one hard move each side found. */
        internal fun pick(g: Game, first: List<List<Line>>, s: List<Score>): List<Int> {
            val n = g.moves.size
            val slips = (0 until n).filter { i -> first[i].isNotEmpty() && g.moves[i] != first[i][0].moves[0] && g.positions[i].legalMoves.size > 1 }
                .map { it to cost(g, s, it) }
                .filter { (i, c) -> c >= 7 && win(s[i], g.positions[i].white) > 12 && win(s[i + 1], g.positions[i].white) < 88 }
                .sortedByDescending { it.second }
            val found = listOf(true, false).mapNotNull { w ->
                (1 until n).filter { i ->
                    g.positions[i].white == w && first[i].size > 1 && g.moves[i] == first[i][0].moves[0] && g.moves[i].to != g.moves[i - 1].to &&
                        win(s[i], w) in 30.0..97.0
                }.map { it to win(first[it][0].score, w) - win(first[it][1].score, w) }.filter { it.second >= 14 }.maxByOrNull { it.second }?.first
            }
            // Neither side may crowd the other out of the guide.
            val (mine, theirs) = slips.partition { g.positions[it.first].white }
            val room = MOST - found.size; val half = room / 2
            val a = mine.take(maxOf(half, room - theirs.size)); val b = theirs.take(room - a.size)
            return ((a + b).map { it.first } + found).distinct().sorted()
        }

        fun build(g: Game, s: List<Score>, bests: List<Move?>, moments: List<Moment>): Review {
            val acc = accuracy(g, s)
            fun side(w: Boolean): SideStats {
                val own = g.moves.indices.filter { g.positions[it].white == w }; val costs = own.map { cost(g, s, it) }
                val think = spent(g, w)
                return SideStats(if (w) acc.first else acc.second, own.count { g.moves[it] == bests[it] }, own.size, costs.count { it >= 5 && it < 10 }, costs.count { it >= 10 && it < 15 }, costs.count { it >= 15 },
                    think.values.takeIf { it.isNotEmpty() }?.average()?.toInt(), think.values.maxOrNull(), think.maxByOrNull { it.value }?.key)
            }
            return Review(s, bests, moments, side(true), side(false))
        }

        /** Thinking time per move: the drop in the clock plus the increment. Move one is left out, as Lichess does not run the clock. */
        fun spent(g: Game, white: Boolean): Map<Int, Int> {
            val own = g.clocks.indices.filter { it < g.moves.size && g.positions[it].white == white }
            return own.zipWithNext().associate { (a, b) -> b to (g.clocks[a] - g.clocks[b] + g.increment * 100).coerceAtLeast(0) }
        }

        /** Lichess's published accuracy: how much winning chance each move kept, with tense stretches counting for more. */
        fun accuracy(g: Game, s: List<Score>): Pair<Int?, Int?> {
            val n = g.moves.size; if (n < 2) return null to null
            val w = listOf(win(Score(15, null), true)) + s.drop(1).map { win(it, true) }
            val size = (n / 10).coerceIn(2, 8)
            val windows = List((size.coerceAtMost(w.size) - 2).coerceAtLeast(0)) { w.take(size) } + w.windowed(size)
            fun dev(x: List<Double>): Double { val m = x.average(); return sqrt(x.sumOf { (it - m).pow(2) } / x.size) }
            fun side(white: Boolean): Int? {
                val own = g.moves.indices.filter { g.positions[it].white == white }; if (own.isEmpty()) return null
                val a = own.map { i ->
                    val b = if (white) w[i] else 100 - w[i]; val c = if (white) w[i + 1] else 100 - w[i + 1]
                    val v = if (c >= b) 100.0 else (103.1668100711649 * exp(-0.04354415386753951 * (b - c)) - 3.166924740191411 + 1).coerceIn(0.0, 100.0)
                    v to dev(windows[i.coerceAtMost(windows.size - 1)]).coerceIn(.5, 12.0)
                }
                val weighted = a.sumOf { it.first * it.second } / a.sumOf { it.second }
                val harmonic = a.size / a.sumOf { 1 / it.first.coerceAtLeast(1e-3) }
                return Math.round((weighted + harmonic) / 2).toInt()
            }
            return side(true) to side(false)
        }

        // ---- saved with the game, so a review is made once
        private fun json(l: Line) = JSONObject().put("m", l.moves.joinToString(" ") { it.uci }).put("cp", l.score.cp ?: JSONObject.NULL).put("mate", l.score.mate ?: JSONObject.NULL)
        private fun score(o: JSONObject) = Score(if (o.isNull("cp")) null else o.getInt("cp"), if (o.isNull("mate")) null else o.getInt("mate"))
        private fun line(o: JSONObject) = Line(o.getString("m").split(' ').filter { it.isNotEmpty() }.map { Move.uci(it) }, score(o))

        fun save(r: Review): String = JSONObject().put("v", 1)
            .put("scores", JSONArray(r.scores.mapIndexed { i, s -> json(Line(listOfNotNull(r.bests[i]), s)) }))
            .put("moments", JSONArray(r.moments.map { m ->
                JSONObject().put("ply", m.ply).put("turn", m.turn.name).put("cost", m.cost).put("best", json(m.best)).put("played", json(m.played))
                    .put("others", JSONArray(m.others.map { json(it) })).put("threat", m.threat?.let { json(it) } ?: JSONObject.NULL)
            })).toString()

        fun load(g: Game, text: String): Review? = try {
            val o = JSONObject(text); val s = o.getJSONArray("scores").let { a -> List(a.length()) { line(a.getJSONObject(it)) } }
            val ms = o.getJSONArray("moments").let { a -> List(a.length()) { a.getJSONObject(it) } }.map { m ->
                Moment(m.getInt("ply"), Turn.valueOf(m.getString("turn")), line(m.getJSONObject("best")), m.getJSONArray("others").let { a -> List(a.length()) { line(a.getJSONObject(it)) } },
                    line(m.getJSONObject("played")), if (m.isNull("threat")) null else line(m.getJSONObject("threat")), m.getDouble("cost"))
            }
            if (o.getInt("v") != 1 || s.size != g.positions.size) null else build(g, s.map { it.score }, s.map { it.moves.firstOrNull() }, ms)
        } catch (_: Exception) { null }
    }
}

/** The short account of the game on the summary page. It points at the turning moment without giving the right move away. */
object Story {
    fun tell(g: Game, r: Review, gm: Map<Int, Odds>): List<String> {
        val out = ArrayList<String>(); val w = g.white.name; val b = g.black.name; val n = (g.moves.size + 1) / 2
        val how = when (g.how) { "checkmate" -> "by checkmate"; "resignation" -> "by resignation"; "on time" -> "on time"; "opponent left" -> "when the opponent left"; else -> "" }
        out += when (g.result) { "1–0" -> "$w beat $b $how"; "0–1" -> "$b beat $w $how"; "½–½" -> "$w and $b drew"; else -> "$w against $b" }.trim() + " in $n moves."
        val early = gm.keys.filter { it in 16..24 }.minByOrNull { kotlin.math.abs(it - 20) }
        if (early != null && g.moves.size > 24) gm.getValue(early).let { o ->
            val (x, d, y) = o.percents(); val gap = x - y
            out += "After ${early / 2} moves " + when { gap >= 20 -> "$w stood better"; gap <= -20 -> "$b stood better"; else -> "it was anyone’s game" } + ". Two grandmasters from there: White wins $x%, draw $d%, Black wins $y%."
        }
        val slips = r.moments.filter { it.turn != Turn.FOUND }
        val winner = when (g.result) { "1–0" -> true; "0–1" -> false; else -> null }
        // The last time the loser let a game that was still alive slip away.
        val key = (if (winner == null) slips.maxByOrNull { it.cost } else slips.lastOrNull { g.positions[it.ply].white != winner && Reviewer.win(it.best.score, winner) < 70 } ?: slips.filter { g.positions[it.ply].white != winner }.maxByOrNull { it.cost })
        if (key != null) out += (if (winner == null) "The biggest swing was " else "The game turned on ") + "${Why.line(g.positions[key.ply], listOf(g.moves[key.ply]))}. " + Why.fault(g.positions[key.ply], key.played, key.best, key.threat, false)
        else if (slips.isEmpty()) out += "Neither side made a serious mistake."
        val missed = slips.filter { it !== key && winner != null && g.positions[it.ply].white != winner && Reviewer.win(it.best.score, !winner) >= 70 }
        if (missed.isNotEmpty()) out += "${if (winner == true) b else w} had been winning, and let it go with ${missed.takeLast(2).joinToString(" and ") { Why.line(g.positions[it.ply], listOf(g.moves[it.ply])) }}."
        return out
    }
}
