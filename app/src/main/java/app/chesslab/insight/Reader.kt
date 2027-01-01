package app.chesslab.insight

import app.chesslab.chess.B
import app.chesslab.chess.End
import app.chesslab.chess.K
import app.chesslab.chess.Move
import app.chesslab.chess.N
import app.chesslab.chess.P
import app.chesslab.chess.Position
import app.chesslab.chess.Q
import app.chesslab.chess.R
import app.chesslab.chess.sqName
import app.chesslab.engine.Engine
import app.chesslab.engine.Line
import app.chesslab.engine.Score
import app.chesslab.engine.Values
import app.chesslab.human.Odds
import app.chesslab.human.Reading
import app.chesslab.human.percents
import app.chesslab.review.Why
import kotlin.math.abs

/** The grandmaster network: for each history, how a grandmaster would move and how the game would end. */
fun interface Masters { suspend fun read(lines: List<List<Position>>): List<Reading> }

/** One thing worth knowing, with what to light up on the board. */
data class Note(val title: String, val text: String, val squares: List<Int> = emptyList(), val arrows: List<Move> = emptyList(), val weight: Double = 1.0, val lasting: Boolean = true)

/** A piece singled out as the best or worst of its side. */
data class Rated(val sq: Int, val text: String, val arrows: List<Move> = emptyList())

data class Plan(
    val white: Boolean, val attack: Boolean, val key: String, val name: String, val why: String, val how: String,
    /** The line in which strong play carries it out, or a plain statement that it does not. */
    val proof: String, val proven: Boolean, val line: List<Move>,
    /** For a pawn break: does it work at once? */
    val timing: String?, val arrows: List<Move>, val squares: List<Int>,
)

data class Insight(
    /** -2 Black clearly better … 2 White clearly better. [fair] are the answers that can be defended. */
    val level: Int, val fair: Set<Int>, val headline: String, val verdict: List<String>, val odds: Odds, val score: Score,
    /** Set when something concrete has to be settled before any plan. */
    val tactic: String?,
    val structure: Note, val centre: String, val assets: Map<Boolean, List<Note>>, val weak: Map<Boolean, List<Weak>>,
    val best: Map<Boolean, Rated>, val worst: Map<Boolean, Rated>, /** Every piece that could fairly be called the worst. */ val lazy: Map<Boolean, Set<Int>>,
    val trades: List<String>, val plans: Map<Boolean, List<Plan>>, val now: String,
    /** Plans that sound reasonable but that strong play does not follow here, for the questions. */
    val foils: List<Foil>,
)

/** A tempting wrong answer, for an attack or for a defence, and what is wrong with it. */
data class Foil(val white: Boolean, val attack: Boolean, val name: String, val why: String)

/** Reads a position the way a strong player explains one. */
class Reader(private val engine: Engine, private val values: Values, private val masters: Masters, private val ms: Int = 900) {

    private class Track(val name: String, val weight: Double, val from: Position, val moves: List<Move>) {
        val positions = moves.runningFold(from) { p, m -> p.play(m) }
    }

    private class Scored(val idea: Idea, val support: Double, val track: Track?, val last: Int, val rank: Double, val done: Boolean)

    suspend fun read(history: List<Position>): Insight? {
        val p = history.last(); if (p.end != End.NONE) return null
        val a = Anatomy(p); val known = Structures.of(a)
        val top = engine.lines(p, 3, ms, emptyList()).ifEmpty { return null }
        val threat = p.pass()?.let { engine.lines(it, 1, ms / 3, emptyList()).firstOrNull() }
        val now = masters.read(listOf(history)).first(); val human = rollouts(history, now)
        val tracks = top.mapIndexed { i, l -> Track("Stockfish", if (i == 0) 1.0 else if (abs(l.score.value - top[0].score.value) < .4) .6 else .2, p, l.moves.take(14)) } + human

        // ---- plans
        // A known structure brings its plans along even when the piece they need has been traded
        fun able(x: Idea) = "knight" !in x.name.lowercase() || a.camp(x.white).knights.isNotEmpty() || !x.attack && a.camp(!x.white).knights.isNotEmpty()
        val ideas = known?.ideas.orEmpty().filter { able(it) } + Plans.of(a, true, known) + Plans.of(a, false, known)
        val classic = known?.ideas.orEmpty().map { it.key }.toSet()
        val scored = ideas.map { rate(it, tracks) }; val chosen = HashMap<Boolean, List<Scored>>()
        for (w in listOf(true, false)) {
            val atk = pick(scored.filter { it.idea.white == w && it.idea.attack }, 2, classic)
            chosen[w] = atk
        }
        for (w in listOf(true, false)) {
            val foe = chosen.getValue(!w).filter { it.idea.attack }; val main = foe.firstOrNull()?.idea
            val pool = scored.filter { it.idea.white == w && !it.idea.attack }.toMutableList()
            val lever = foe.firstOrNull { it.idea.lever != null && p[it.idea.lever] == 0 && top[0].moves[0].to != it.idea.lever }?.idea
            if (lever != null && file(lever.lever!!) in 1..6) pool += rate(Plans.prevent(a, w, lever.lever, lever), tracks)
            val def = pick(pool.map { s -> Scored(s.idea, s.support, s.track, s.last, s.rank * when { main != null && main.key in s.idea.answers -> 1.35; foe.any { it.idea.key in s.idea.answers } -> 1.15; else -> .8 }, s.done) }, 2, classic)
            chosen[w] = chosen.getValue(w) + def
        }
        val plans = chosen.mapValues { (_, l) -> l.map { plan(it, p, top[0], threat) } }

        // ---- pieces
        val worth = values.values(p); val rate = ratings(a, worth)
        val best = HashMap<Boolean, Rated>(); val worst = HashMap<Boolean, Rated>(); val lazy = HashMap<Boolean, Set<Int>>()
        for (w in listOf(true, false)) {
            val c = a.camp(w); val own = rate.filter { (s, _) -> (p[s] > 0) == w && abs(p[s]) != Q }.toList().sortedBy { it.second }
            if (own.size < 2) continue
            val bad = own.firstOrNull { (s, v) -> v <= own[0].second + .15 && lazyBecause(a, s) != null } ?: own.first()
            worst[w] = Rated(bad.first, lowly(a, bad.first, tracks), home(a, bad.first, tracks)); lazy[w] = own.filter { (s, v) -> v <= bad.second + .03 || v <= bad.second + .07 && lazyBecause(a, s) != null }.map { it.first }.toSet() + bad.first
            own.reversed().firstOrNull { (s, _) -> s != bad.first && proud(a, s) != null }?.let { (s, _) -> best[w] = Rated(s, "The ${PIECE[abs(p[s])]} on ${sqName(s)} ${proud(a, s)}. ${if (c.pieces.size > 2) "Keep it, and expect ${side(!w)} to offer a trade for it." else "Everything else should help it."}") }
        }

        // ---- the verdict
        val weak = mapOf(true to a.weaknesses(true), false to a.weaknesses(false)); val assets = mapOf(true to assets(a, true, weak), false to assets(a, false, weak))
        val s = top[0].score; val cp = s.mate?.let { if (it > 0) 2000 else -2000 } ?: s.cp ?: 0
        fun grade(x: Double, slight: Double, clear: Double) = if (abs(x) < slight) 0 else (if (abs(x) < clear) 1 else 2) * if (x > 0) 1 else -1
        val level = grade(cp / 100.0, .5, 1.5); val felt = grade((now.odds.white - now.odds.black).toDouble(), .14, .42)
        val fair = setOf(level) + (if (abs(level - felt) == 1 && abs(cp) < 200) setOf(felt) else emptySet()) + listOf(.5, 1.5).flatMap { t -> if (abs(abs(cp) / 100.0 - t) < .12) listOf((if (t < 1) 0 else 1) * (if (cp >= 0) 1 else -1), (if (t < 1) 1 else 2) * (if (cp >= 0) 1 else -1)) else emptyList() }
        val haul = Why.haul(p, top[0].moves, p.white); val san = p.san(top[0].moves[0])
        val tactic = when {
            s.mate != null && abs(s.mate) <= 6 -> "There is a forced mate here: ${Why.line(p, top[0].moves.take(2 * abs(s.mate) - 1))}. Plans can wait."
            haul.net >= 2 -> "Settle the tactics first: $san wins ${Why.goods(haul.won, haul.lost)} (${Why.line(p, top[0].moves.take(haul.plies))}). The plans below are for the position after that."
            threat == null || (threat.score.value - s.value) * (if (p.white) -1 else 1) < 1.5 -> null
            else -> Why.danger(p, threat)?.replace("was threatening", "threatens")?.let { "$it The next move has to deal with that, so check every plan against it." }
        }
        return Insight(level, fair, HEAD.getValue(level), verdict(a, level, felt, now.odds, s, assets, tactic != null, a.oppositeCastling || known?.name == "King’s Indian chain"), now.odds, s, tactic,
            if (a.endgame) ending(a) else Note(known?.name ?: "No standard structure", known?.meaning ?: shape(a), known?.squares.orEmpty()), centre(a), assets, weak, best, worst, lazy,
            trades(a, now.odds, rate), plans, next(p, top, now, scored), foils(a, tracks, best, scored, top[0], threat).filter { f -> plans.getValue(f.white).none { it.name == f.name } })
    }

    /** Lets the grandmaster network play on from its three likeliest moves. */
    private suspend fun rollouts(history: List<Position>, now: Reading, plies: Int = 12): List<Track> {
        val first = now.moves.take(3).filterIndexed { i, m -> i == 0 || m.p >= .08f }
        val runs = first.map { arrayListOf(it.move) }; val lines = first.map { history + history.last().play(it.move) }.toMutableList()
        repeat(plies - 1) {
            val live = lines.indices.filter { lines[it].last().end == End.NONE }; if (live.isEmpty()) return@repeat
            masters.read(live.map { lines[it] }).forEachIndexed { k, r -> val i = live[k]; val m = r.moves.first().move; runs[i] += m; lines[i] = lines[i] + lines[i].last().play(m) }
        }
        return runs.mapIndexed { i, r -> Track("The grandmaster network", .5 + .6 * first[i].p, history.last(), r) }
    }

    /** How much of what strong play does belongs to this plan. Early moves count for more. */
    private fun rate(x: Idea, tracks: List<Track>): Scored {
        var sum = 0.0; var norm = 0.0; var track: Track? = null; var last = -1; var high = 0.0; var done = false
        for (t in tracks) {
            var mine = 0.0; var until = -1; var goal = -1
            for ((i, m) in t.moves.withIndex()) {
                if (t.positions[i].white != x.white) continue
                val d = t.weight * (1 - i * .045); val v = x.serves(t.positions[i], m); norm += d; sum += d * v
                if (v >= .7) { mine += v * (1 - i * .03); until = i }
                if (goal < 0 && x.goal != null && x.goal.invoke(t.positions[i], m) > 0) goal = i
            }
            // A line that reaches the point of the plan beats one that only prepares it.
            val value = mine * (.5 + t.weight / 2) + if (goal >= 0) 1.5 * t.weight else 0.0
            if (value > high) { high = value; track = t; last = if (goal >= 0) goal else until; done = goal >= 0 || x.goal == null }
        }
        val support = if (norm > 0) sum / norm else 0.0
        return Scored(x, support, track, last, x.weight * (.4 + 1.7 * support.coerceAtMost(.6)) * (if (x.goal == null) 1.0 else if (done) 1.12 else .85), done)
    }

    /** The best plans that are not two names for the same moves. */
    private fun pick(x: List<Scored>, n: Int, classic: Set<String>): List<Scored> {
        val out = ArrayList<Scored>()
        for (s in x.sortedByDescending { it.rank }) {
            if (out.size == n) break
            if (s.track == null && s.idea.key !in classic) continue // a plan nobody follows, and not a classic either
            if (s.rank < .3 || out.isNotEmpty() && (s.track == null || s.rank < .45 * out[0].rank)) continue
            if (out.any { it.idea.lever != null && it.idea.lever == s.idea.lever || it.idea.squares.isNotEmpty() && it.idea.squares == s.idea.squares }) continue
            out += s
        }
        return out
    }

    private suspend fun plan(s: Scored, p: Position, best: Line, threat: Line?): Plan {
        val x = s.idea; val shown = s.track?.moves?.take((s.last + 1).coerceAtMost(11)).orEmpty()
        val proof = if (s.track != null) (if (s.done) "${s.track.name} plays it: " else "${s.track.name} only prepares it so far: ") + "${Why.line(p, shown)}." else "This is the usual idea in such positions, but neither Stockfish nor the grandmaster network starts on it in the next few moves. Something else comes first."
        return Plan(x.white, x.attack, x.key, x.name, x.why, x.how, proof, s.track != null, shown, x.lever?.let { timing(x, it, p, best, threat) }, x.arrows, x.squares)
    }

    /** The question that separates a plan from a blunder: is the break ready? */
    private suspend fun timing(x: Idea, to: Int, p: Position, best: Line, threat: Line?): String? {
        val q = if (p.white == x.white) p else p.pass() ?: return null; val m = q.legalMoves.filter { it.to == to && abs(q[it.from]) == P && !q.isCapture(it) }.firstOrNull() ?: return null
        val ref = if (p.white == x.white) best else threat ?: return null
        val l = engine.lines(q, 1, ms / 3, listOf(m)).firstOrNull() ?: return null; val sign = if (x.white) 1 else -1
        val loss = (ref.score.value - l.score.value) * sign; val name = q.san(m); val turn = if (p.white == x.white) "" else "If it were ${side(x.white)}’s move: "
        return turn + when {
            loss <= .25 -> "$name works right away."
            loss <= .7 -> "$name is possible now but a little early. It costs about ${"%.1f".format(java.util.Locale.US, loss)} of a pawn, so one more preparing move helps."
            else -> "$name is not ready. After ${Why.line(q.play(m), l.moves.drop(1).take(3))} ${side(x.white)} is worse off by ${if (loss > 9) "a lot" else "about ${"%.1f".format(java.util.Locale.US, loss)} pawns"} than with the best move. Prepare it first."
        }
    }

    private fun next(p: Position, top: List<Line>, now: Reading, scored: List<Scored>): String {
        val m = top[0].moves[0]; val gm = now.moves[0]; val rank = now.moves.indexOfFirst { it.move == m }; val w = p.white
        fun serves(x: Move) = scored.filter { it.idea.white == w && it.idea.serves(p, x) >= .5 && it.rank > .3 }.maxByOrNull { it.rank }?.idea
        val lead = if (gm.move == m) "${Why.line(p, listOf(m))} is both Stockfish’s choice and the move a grandmaster is most likely to play (${Math.round(gm.p * 100)}%)." else "Stockfish prefers ${Why.line(p, listOf(m))}. A grandmaster would most likely play ${p.san(gm.move)} (${Math.round(gm.p * 100)}%)" + (if (rank in 1..4) ", with ${p.san(m)} at ${Math.round(now.moves[rank].p * 100)}%." else ".")
        val x = serves(m); val y = serves(gm.move)
        val h = Why.haul(p, top[0].moves, w); val gain = if (h.net == 1) " ${p.san(m)} wins ${Why.goods(h.won, h.lost)}." else ""
        return lead + gain + (if (x != null) " ${p.san(m)} belongs to this plan: ${x.name}." else "") + if (gm.move != m && y != null && y.key != x?.key) " ${p.san(gm.move)} belongs to: ${y.name}." else ""
    }

    // ---- pieces

    /** Value of each piece against the usual for its kind in this position. 1 is normal. */
    private fun ratings(a: Anatomy, worth: Map<Int, Double>): Map<Int, Double> {
        val p = a.p; val typical = doubleArrayOf(0.0, 0.0, 1.0, 1.04, 1.13, 1.5)
        val raw = (a.white.pieces + a.black.pieces).filter { s -> val w = p[s] > 0; worth.containsKey(s) && !(p.attackers(s, !w).isNotEmpty() && p.attackers(s, w).isEmpty()) }.associateWith { worth.getValue(it) / typical[abs(p[it])] }
        // Only pieces of one side are compared: the engine's numbers lean towards whoever is not to move
        return raw.mapValues { (s, v) -> v / raw.filterKeys { (p[it] > 0) == (p[s] > 0) }.values.average() }
    }

    private fun lazyBecause(a: Anatomy, s: Int): String? {
        val p = a.p; val w = p[s] > 0; val c = a.camp(w); val t = abs(p[s]); val n = c.mobility(s); val squares = if (n == 0) "no safe square" else if (n == 1) "only one safe square" else "only $n safe squares"
        return when {
            s in c.asleep && p.fullmove > 6 -> "has not moved yet" + if (n <= 2) " and has $squares" else ""
            t == B && a.badBishop(s) -> "is shut in by its own pawns on ${and(a.cage(s).take(3).map { sqName(it) })}, which stand on its colour"
            t == R && c.on(file(s)).isNotEmpty() && rank(s, w) == 0 && n <= 5 -> "has no open file: its own pawn on ${sqName(c.on(file(s)).minByOrNull { rank(it, w) }!!)} is in the way"
            t == N && (file(s) in intArrayOf(0, 7) || rank(s, w) == 0) -> "stands on the edge, where a knight reaches few squares"
            n <= 3 && !(t == N && rank(s, w) >= 3) -> "has $squares"
            t == B && a.cage(s).any { it in p.hits(s) } -> "looks at its own pawn${if (a.cage(s).size > 1) "s" else ""} on ${and(a.cage(s).take(2).map { sqName(it) })}"
            else -> null
        }
    }

    private fun lowly(a: Anatomy, s: Int, tracks: List<Track>): String {
        val p = a.p; val way = home(a, s, tracks)
        return "The ${PIECE[abs(p[s])]} on ${sqName(s)} " + (lazyBecause(a, s) ?: "does the least for ${side(p[s] > 0)} at the moment") + ". " + if (way.isNotEmpty()) "It wants to go to ${sqName(way.last().to)}" + (if (way.size > 1) ", by way of ${and(way.dropLast(1).map { sqName(it.to) })}" else "") + "." else if (abs(p[s]) == B && a.badBishop(s)) "Trade it if you can, or move the pawns off its colour." else "Ask where it would do something useful, and how many moves that takes."
    }

    /** Where strong play takes this piece, without trades. */
    private fun home(a: Anatomy, s: Int, tracks: List<Track>): List<Move> {
        for (t in tracks.sortedByDescending { it.weight }) {
            var at = s; val out = ArrayList<Move>()
            for ((i, m) in t.moves.withIndex()) { if (m.to == at && m.from != at) break; if (m.from == at) { if (t.positions[i].isCapture(m)) break; out += Move(m.from, m.to); at = m.to; if (out.size == 3) break } }
            out.indexOfFirst { it.to == at }.let { if (it >= 0) while (out.size > it + 1) out.removeAt(out.size - 1) }; if (out.isNotEmpty() && out.last().to == s) out.clear()
            if (out.isNotEmpty() && out.last().to != s && (t2(a, s) != R || file(out.last().to) != file(s)) && (t2(a, s) == N || better(t, out, a, s))) return out
        }
        return a.posts(a.p[s] > 0).firstOrNull { it.from == s && it.route.isNotEmpty() && it.weight >= .9 }?.let { arrows(s, it.route) }.orEmpty()
    }

    private fun t2(a: Anatomy, s: Int) = abs(a.p[s])
    /** Does the piece really see more from where it ends up? */
    private fun better(t: Track, way: List<Move>, a: Anatomy, s: Int): Boolean {
        val i = t.moves.indexOf(way.last()); if (i < 0) return false; val q = t.positions[i + 1]
        return Camp(q, a.p[s] > 0).mobility(way.last().to) > a.camp(a.p[s] > 0).mobility(s)
    }

    private fun proud(a: Anatomy, s: Int): String? {
        val p = a.p; val w = p[s] > 0; val c = a.camp(w); val o = a.camp(!w); val t = abs(p[s]); val n = c.mobility(s)
        val eye = p.hits(s).any { gap(it, o.king) <= 1 } && !a.endgame
        return when {
            t == N && a.posts(w).any { it.from == s && it.to == s } -> "is on a square no enemy pawn can attack" + if (eye) ", right next to the king" else ""
            t == R && rank(s, w) == 6 -> "has reached the seventh rank, where it attacks pawns from the side"
            t == R && file(s) in a.openFiles -> "owns the open ${fileName(file(s))}"
            t == R && file(s) in a.halfOpen(w) -> "has the half-open ${fileName(file(s))} to work on"
            t == B && n >= 7 -> "has a clear diagonal and $n squares to choose from" + if (eye) ", some of them around the king" else ""
            eye -> "already looks at the squares around the enemy king"
            t == N && n >= 6 -> "is well centralised and reaches $n squares"
            n >= 8 -> "is active, with $n squares to choose from"
            else -> null
        }
    }

    // ---- what each side has

    private fun assets(a: Anatomy, w: Boolean, weak: Map<Boolean, List<Weak>>): List<Note> {
        val p = a.p; val c = a.camp(w); val o = a.camp(!w); val out = ArrayList<Note>(); val he = side(!w)
        val up = Why.balance(p, w); fun n(t: Int, x: Camp) = (0..63).count { p[it] == if (x.white) t else -t }
        if (up >= 1) { val won = (Q downTo P).flatMap { t -> List((n(t, c) - n(t, o)).coerceAtLeast(0)) { t } }; val lost = (Q downTo P).flatMap { t -> List((n(t, o) - n(t, c)).coerceAtLeast(0)) { t } }; out += Note("Material", "Ahead by ${Why.goods(won, lost)}.", weight = .8 + .5 * up) }
        if (a.bishopPair == w) out += Note("The two bishops", "They cover both colours, and ${he}’s knights or single bishop cannot. " + if (a.centre == Centre.CLOSED) "With the centre closed that is worth little until lines open." else "The more pawns leave the board, the more this counts.", c.bishops, weight = if (a.centre == Centre.CLOSED) .5 else .85)
        if (c.space - o.space >= 2 && !a.endgame) out += Note("More space", "${side(w)}’s pawns have taken more of the centre, so the pieces behind them can change wings faster.", c.pawns.filter { rank(it, w) >= 3 && file(it) in 2..5 }, weight = .5 + .12 * (c.space - o.space))
        val lead = o.asleep.size - c.asleep.size + (if (c.castled && !o.castled) 1 else 0) - if (o.castled && !c.castled) 1 else 0
        if (lead >= 2 && !a.endgame && p.fullmove < 22) out += Note("Ahead in development", "$he still has ${if (o.asleep.isEmpty()) "the king in the middle" else "the ${and(o.asleep.map { PIECE[abs(p[it])] + " on " + sqName(it) })} at home"}. This lead is gone in a few moves unless it is used.", o.asleep, weight = .5 + .25 * lead, lasting = false)
        val dw = a.danger(w); val db = a.danger(!w)
        if (db - dw >= .5) out += Note("The safer king", weak.getValue(!w).firstOrNull { it.flaw == Flaw.KING }?.text ?: "$he’s king has less cover.", listOf(o.king), weight = .4 + .6 * (db - dw), lasting = o.castled)
        a.openFiles.filter { f -> c.rooks.any { file(it) == f } && o.rooks.none { file(it) == f } && o.queens.none { file(it) == f } }.firstOrNull()?.let { f -> out += Note("The open ${fileName(f)}", "${side(w)}’s rook has it to itself.", c.rooks.filter { file(it) == f }, weight = .7, lasting = false) }
        c.knights.firstOrNull { s -> a.posts(w).any { it.from == s && it.to == s && c.pawnGuards(s) > 0 } && rank(s, w) >= 4 }?.let { out += Note("A knight on ${sqName(it)}", "It is protected by a pawn and no pawn can chase it.", listOf(it), weight = .8) }
        c.pawns.filter { c.passed(it) }.maxByOrNull { rank(it, w) }?.let { s -> out += Note("A passed pawn on ${sqName(s)}", if (c.pawnGuards(s) > 0) "It is protected by another pawn, so $he can never simply take it." else "No pawn can stop it. Its value grows as pieces come off.", listOf(s), weight = .3 + .12 * rank(s, w) + if (a.endgame) .4 else 0.0) }
        val mine = weak.getValue(w).filter { it.flaw != Flaw.KING }; val theirs = weak.getValue(!w).filter { it.flaw != Flaw.KING }; val d = theirs.sumOf { it.weight } - mine.sumOf { it.weight }
        if (d >= .6) out += Note("The sounder structure", if (theirs.size == 1) "$he has a weak point on ${sqName(theirs[0].sq)}" + (if (mine.isEmpty()) ", ${side(w)} has none." else ", and ${side(w)}’s weak points matter less.") else "$he has weak points on ${and(theirs.take(3).map { sqName(it.sq) })}" + if (mine.isEmpty()) ". ${side(w)} has none." else ", ${side(w)} only on ${and(mine.take(2).map { sqName(it.sq) })}.", theirs.take(3).map { it.sq }, weight = .35 + .35 * d)
        o.bishops.firstOrNull { a.badBishop(it) }?.let { s -> if (c.bishops.none { a.badBishop(it) }) out += Note("The better minor piece", "$he’s bishop on ${sqName(s)} is blocked by its own pawns on ${and(a.cage(s).take(3).map { sqName(it) })}.", listOf(s) + a.cage(s), weight = .65) }
        // Activity: safe squares reached, with those in the enemy half counting half as much again
        fun reach(x: Camp, t: Int) = p.hits(t).count { q -> (p[q] == 0 || (p[q] > 0) != x.white) && o(a, x).pawnGuards(q) == 0 }.toDouble() + .5 * p.hits(t).count { rank(it, x.white) >= 4 }
        val mineA = c.pieces.sumOf { reach(c, it) }; val hisA = o.pieces.sumOf { reach(o, it) }
        if (c.pieces.size > 2 && mineA - hisA >= 7 && mineA > 1.22 * hisA) { val stars = c.pieces.filter { abs(p[it]) != Q }.sortedByDescending { reach(c, it) / (if (abs(p[it]) == N) 8.0 else 13.0) }.take(2)
            out += Note("The more active pieces", "${side(w)}’s pieces reach more squares, above all the ${and(stars.map { PIECE[abs(p[it])] + " on " + sqName(it) })}. That counts only while they stay on and stay busy.", stars, weight = (.35 + 1.1 * (mineA / hisA - 1)).coerceAtMost(1.1), lasting = false) }
        return out.sortedByDescending { it.weight }.take(4)
    }

    private fun o(a: Anatomy, x: Camp) = a.camp(!x.white)

    private fun verdict(a: Anatomy, level: Int, felt: Int, o: Odds, s: Score, assets: Map<Boolean, List<Note>>, sharp: Boolean, race: Boolean): List<String> {
        val (w, d, b) = o.percents(); val out = ArrayList<String>()
        out += "Two grandmasters from here: White wins $w%, draw $d%, Black wins $b%. " + when {
            abs(s.value) >= 2.5 && (if (s.value > 0) o.white else o.black) < .6f -> "Stockfish gives ${s.text}, which is winning. Trust that here: grandmasters rarely play on in positions like this, so the network has seen few and is too cautious."
            level == felt || level * felt > 0 -> "Stockfish agrees: ${s.text}."
            level == 0 -> "Stockfish says it is level (${s.text}), so this is a position that is easier to play for ${side(felt > 0)}, not one that is objectively better."
            felt == 0 -> "Stockfish sees more for ${side(level > 0)} (${s.text}) than shows in practice. It takes precise moves to prove it."
            else -> "Stockfish disagrees and gives ${s.text}. " + if (sharp) "There is something concrete here that the eye misses." else "Feeling and calculation point in different directions here, so check lines before trusting either."
        }
        fun lower(x: String) = if (x.startsWith("A ") || x.startsWith("The ") || x.startsWith("More") || x.startsWith("Ahead") || x == "Material") x.replaceFirstChar { it.lowercase() } else x
        fun names(x: Boolean) = assets.getValue(x).take(2).map { lower(it.title).replace("ahead in development", "a lead in development").replace("material", "extra material") }
        val wn = names(true); val bn = names(false); val lead = if (level != 0) level > 0 else if (felt != 0) felt > 0 else null
        if (wn.isNotEmpty() || bn.isNotEmpty()) out += when {
            lead == null && wn.isNotEmpty() && bn.isNotEmpty() -> "White has ${and(wn)}. Black has ${and(bn)}. They balance out."
            lead == null -> "${side(wn.isNotEmpty())} has ${and(wn.ifEmpty { bn })}, but not enough of it to matter yet."
            else -> { val x = names(lead); val y = names(!lead)
                (if (x.isNotEmpty()) "${side(lead)} has ${and(x)}." else "No single feature explains ${side(lead)}’s edge, so trust the lines here more than the looks.") + if (y.isNotEmpty()) " ${side(!lead)} has ${and(y)}${if (x.isEmpty()) "" else " in return"}" + (if (x.isEmpty()) "." else if (level == 0) ", which just about balances it." else ", which is not quite enough.") else "" }
        }
        // Steinitz: a passing advantage has to be used, a lasting one can be nursed.
        if (lead != null && !sharp) assets.getValue(lead).firstOrNull()?.let { t ->
            out += if (race) "This is a race, so neither side has time to improve slowly. Before every quiet move, count who gets there first."
            else if (!t.lasting) "This edge will not last by itself, so ${side(lead)} has to do something with it in the next few moves, and ${side(!lead)} mainly needs to get through them."
            else if (t.title == "Material") "Extra material stays. ${side(lead)} has time and should look for safety and trades, ${side(!lead)} needs complications."
            else "This is a lasting edge, so ${side(lead)} can improve slowly and should not rush. ${side(!lead)} must find activity before the squeeze tells."
        }
        return out
    }

    private fun shape(a: Anatomy): String {
        val w = a.white; val b = a.black
        fun isl(c: Camp) = "${side(c.white)} has ${c.islands} group${if (c.islands == 1) "" else "s"} of pawns"
        fun more(r: IntRange) = w.pawns.count { file(it) in r } - b.pawns.count { file(it) in r }
        val l = more(0..3); val k = more(4..7)
        val wings = when {
            l * k < 0 -> "${side(l > 0)} has the extra pawn on the queenside and ${side(k > 0)} on the kingside. That is where each side will try to make a passed pawn later. "
            l != 0 || k != 0 -> "${side(if (l != 0) l > 0 else k > 0)} has the extra pawn on the ${if (l != 0) "queenside" else "kingside"}, and with it a possible passed pawn later. "
            else -> "The pawns are spread evenly over both wings. "
        }
        return "This is not one of the standard formations, so read it from the facts. " + wings + if (w.islands == b.islands) "Neither side’s pawns are clearly easier to look after." else "${isl(w)}, and ${isl(b)}. Fewer groups are easier to protect, which favours ${side(w.islands < b.islands)} in the long run."
    }

    private fun ending(a: Anatomy): Note {
        val w = a.white; val b = a.black; fun kinds(c: Camp) = c.pieces.map { abs(a.p[it]) }.sorted()
        val k = kinds(w); val j = kinds(b)
        return when {
            k.isEmpty() && j.isEmpty() -> Note("Pawn ending", "Only kings and pawns are left, so everything can be calculated. The king that gets in front decides, and a spare pawn move at the right time can be worth more than a pawn.")
            k == listOf(R) && j == listOf(R) -> Note("Rook ending", "Rook endings are drawn more often than they look. Activity comes before pawns: an active rook and king usually make up for one pawn. Rooks belong behind passed pawns, your own or the enemy’s.")
            k.all { it == Q } && j.all { it == Q } && k.isNotEmpty() && j.isNotEmpty() -> Note("Queen ending", "King safety and a far advanced passed pawn matter more than the number of pawns. The side with the safer king can push. The other side looks for endless checks.")
            a.oppositeBishops && k.size == 1 && j.size == 1 -> Note("Bishops of opposite colours", "Neither bishop can contest the other’s squares, so the defender can often build a wall even two pawns down. To win you need passed pawns on both wings.", a.white.bishops + a.black.bishops)
            k == listOf(B) && j == listOf(B) -> Note("Bishops of the same colour", "Put your pawns on the other colour from the bishop. Pawns on its own colour are targets and get in its way.", a.white.bishops + a.black.bishops)
            k.size == 1 && j.size == 1 && setOf(k[0], j[0]) == setOf(N, B) -> Note("Bishop against knight", "Pawns on both wings and open lines favour the bishop. Pawns on one wing, or blocked ones, favour the knight.", a.white.minors + a.black.minors)
            k == listOf(N) && j == listOf(N) -> Note("Knight ending", "These play much like pawn endings. An extra pawn usually wins, and a passed pawn far from the kings is the strongest asset.")
            else -> Note("Endgame", "The king is now a fighting piece. Weak pawns are easier to attack and passed pawns grow with every trade, so small lasting advantages count for more than activity that fades.")
        }
    }

    private fun centre(a: Anatomy): String = if (a.endgame) "With this little left, count three things: whose king is more active, whose pawns can be attacked, and who can make a passed pawn first." else when (a.centre) {
        Centre.CLOSED -> "The centre is closed. An attack on the wing is safe to start, because it cannot be punished in the middle. Knights tend to be better than bishops."
        Centre.OPEN -> "The centre is open. Development and king safety come first, and a pawn storm on the wing usually backfires. Bishops and rooks gain in value."
        Centre.QUIET -> "The centre is quiet but not settled: one pair of pawns is locked and the other can still advance. Before you start anything on the wing, check what happens if the centre opens."
        Centre.TENSION -> "The centre is in tension: pawns can take each other. Look at each exchange before every move, and do not release it without getting something for it."
        Centre.HALF -> "The centre is partly open. Whoever opens it should have the better placed pieces at that moment."
    }

    // ---- what to trade

    /** Takes the same pieces off for both sides and asks the grandmaster network again. */
    private suspend fun trades(a: Anatomy, o: Odds, rate: Map<Int, Double>): List<String> {
        val p = a.p; if (p.inCheck) return emptyList(); val tests = ArrayList<Triple<String, Position, Boolean?>>()
        fun without(vararg s: Int): Position? { val b = p.without(s.toList()); return if (b.valid) b else null }
        if (a.white.queens.size == 1 && a.black.queens.size == 1) without(a.white.queens[0], a.black.queens[0])?.let { tests += Triple("Trading queens", it, null) }
        for (w in listOf(true, false)) {
            val mine = a.camp(w).minors.maxByOrNull { rate[it] ?: 0.0 }; val his = a.camp(!w).minors.minByOrNull { rate[it] ?: 9.0 }; if (mine == null || his == null) continue
            without(mine, his)?.let { tests += Triple("Trading ${side(w)}’s ${PIECE[abs(p[mine])]} on ${sqName(mine)} for ${side(!w)}’s ${PIECE[abs(p[his])]} on ${sqName(his)}", it, w) }
        }
        if (tests.isEmpty()) return emptyList()
        val r = masters.read(listOf(listOf(p)) + tests.map { listOf(it.second) }); val now = r[0].odds.score(true); val base = engine.lines(p, 1, ms / 6, emptyList()).firstOrNull()?.score?.value ?: return emptyList()
        // The network has never seen a game where pieces vanish, so it needs the engine to agree
        return tests.zip(r.drop(1)).mapNotNull { (t, x) -> val d = x.odds.score(true) - now; if (abs(d) < .05f) return@mapNotNull null; val e = (engine.lines(t.second, 1, ms / 6, emptyList()).firstOrNull()?.score?.value ?: base) - base; if (e * d <= 0 || abs(e) < .25) null else abs(d) to "${t.first} would help ${side(d > 0)}: White’s expected score goes from ${Math.round(now * 100)}% to ${Math.round(x.odds.score(true) * 100)}%." }.sortedByDescending { it.first }.take(2).map { it.second }
    }

    // ---- plausible plans that are wrong here

    private suspend fun foils(a: Anatomy, tracks: List<Track>, best: Map<Boolean, Rated>, scored: List<Scored>, top: Line, threat: Line?): List<Foil> {
        val p = a.p; val out = ArrayList<Foil>()
        // Pawn breaks that lose something: the most instructive mistakes
        for (w in listOf(true, false)) {
            val q = (if (p.white == w) p else p.pass()) ?: continue; val ref = (if (p.white == w) top else threat) ?: continue; val sign = if (w) 1 else -1
            for (l in a.levers(w).take(4)) {
                val m = Move(l.from, l.to); if (m !in q.legalMoves) continue
                val x = engine.lines(q, 1, ms / 5, listOf(m)).firstOrNull() ?: continue; val loss = (ref.score.value - x.score.value) * sign; if (loss < .8) continue
                val why = "${q.san(m)} sounds active, but it runs into ${Why.line(q.play(m), x.moves.drop(1).take(3))} and costs about ${if (loss > 9) "the game" else "%.1f".format(java.util.Locale.US, loss) + " pawns"}."
                out += Foil(w, true, "Break at once with ${sqName(l.to)}", why); out += Foil(w, false, "Hit back at once with ${sqName(l.to)}", why)
            }
        }
        // Plans that fit other positions of this kind, but that no strong line follows here
        for (s in scored) if (s.track == null) out += Foil(s.idea.white, s.idea.attack, s.idea.name, "It is a real plan, but not now: neither Stockfish nor the grandmaster network makes a move towards it in the lines here.")
        for (w in listOf(true, false)) for ((name, s) in loose(a, w, best[w]?.sq)) if (rate(Idea("foil", w, true, "", "", "", 1.0, serves = s), tracks).track == null) for (k in listOf(true, false)) out += Foil(w, k, name, "No strong line here goes that way.")
        return out.distinctBy { Triple(it.white, it.attack, it.name) }
    }

    /** Ideas that come to mind in almost any position. */
    private fun loose(a: Anatomy, w: Boolean, best: Int?): List<Pair<String, Serves>> {
        val p = a.p; val c = a.camp(w); val o = a.camp(!w); val all = ArrayList<Pair<String, Serves>>()
        fun pawns(files: IntRange): Serves = { q, m -> if (abs(q[m.from]) == P && rank(m.to, w) >= 3 && file(m.to) in files) 1.0 else 0.0 }
        if (a.queensOn) all += "Offer a queen trade and head for an endgame" to swaps("Q")
        if (best != null && c.pieces.size > 3) all += "Exchange the ${PIECE[abs(p[best])]} on ${sqName(best)}" to { q: Position, m: Move -> if (m.from == best && q.isCapture(m)) 1.0 else 0.0 }
        if (!a.endgame && c.on(6).isNotEmpty() && c.on(7).isNotEmpty()) all += "Advance the g- and h-pawns" to pawns(6..7)
        if (!a.endgame && c.on(0).isNotEmpty() && c.on(1).isNotEmpty()) all += "Advance the a- and b-pawns" to pawns(0..1)
        if (o.castled && a.attackers(!w).size <= 2 && !a.endgame && c.pieces.size > 3) all += "Bring every piece to the enemy king" to { q: Position, m: Move -> if (abs(q[m.from]) in N..Q && gap(m.to, o.king) <= 2) 1.0 else 0.0 }
        listOf(1, 6, 0, 7).firstOrNull { f -> f !in a.openFiles && c.on(f).any { rank(it, w) <= 2 } && c.rooks.size > 1 && c.rooks.none { file(it) == f } }?.let { f -> all += "Put the rooks on the ${fileName(f)}" to { q: Position, m: Move -> if (abs(q[m.from]) == R && file(m.to) == f) 1.0 else 0.0 } }
        return all
    }

    companion object {
        val HEAD = mapOf(2 to "White is clearly better", 1 to "White is slightly better", 0 to "The position is level", -1 to "Black is slightly better", -2 to "Black is clearly better")
    }
}
