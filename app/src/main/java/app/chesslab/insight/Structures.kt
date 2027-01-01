package app.chesslab.insight

import app.chesslab.chess.B
import app.chesslab.chess.Move
import app.chesslab.chess.N
import app.chesslab.chess.P
import app.chesslab.chess.Position
import app.chesslab.chess.Q
import app.chesslab.chess.R
import app.chesslab.chess.K
import app.chesslab.chess.sqName
import app.chesslab.chess.sqOf
import kotlin.math.abs

typealias Serves = (Position, Move) -> Double

/**
 * A plan one side could follow. [serves] says how far a move belongs to it, from 0 to 1, which is how a
 * plan is tested against the moves strong play really makes. [answers] are the plans it is a defence to.
 */
class Idea(
    val key: String, val white: Boolean, val attack: Boolean, val name: String, val why: String, val how: String, val weight: Double,
    val answers: Set<String> = emptySet(), val arrows: List<Move> = emptyList(), val squares: List<Int> = emptyList(),
    /** Where the pawn lands, when the plan is a pawn break. */
    val lever: Int? = null,
    /** The move that completes the plan, as opposed to those that prepare it. */
    val goal: Serves? = null, val serves: Serves,
)

/** A known pawn formation. [meaning] says what it gives and takes away. */
class Structure(val name: String, val meaning: String, val squares: List<Int>, val ideas: List<Idea>)

/** Writes plans from the point of view of one side, so the same words serve both colours. {e5} becomes the real square. */
class Kit(val a: Anatomy, val h: Boolean) {
    val p = a.p; val me = a.camp(h); val foe = a.camp(!h)
    fun s(n: String): Int = sqOf(n).let { if (h) it else it xor 56 }
    fun t(x: String): String = Regex("""\{([a-h][1-8]|\+|-|dark|light)\}""").replace(x) { m -> when (m.groupValues[1]) { "+" -> side(h); "-" -> side(!h); "dark", "light" -> if (h) m.groupValues[1] else if (m.groupValues[1] == "dark") "light" else "dark"; else -> sqName(s(m.groupValues[1])) } }
    fun has(vararg n: String) = n.all { s(it) in me.pawns }
    fun foe(vararg n: String) = n.all { s(it) in foe.pawns }
    fun none(f: Char) = me.on(f - 'a').isEmpty()
    fun foeNone(f: Char) = foe.on(f - 'a').isEmpty()
    fun foeAny(vararg n: String) = n.any { s(it) in foe.pawns }
    fun any(vararg n: String) = n.any { s(it) in me.pawns }

    fun pawn(vararg n: String, v: Double = 1.0): Serves { val q = n.map { s(it) }; return { p, m -> if (abs(p[m.from]) == P && m.to in q) v else 0.0 } }
    fun go(kinds: String, vararg n: String, v: Double = 1.0): Serves { val q = n.map { s(it) }; val k = kinds.map { " PNBRQK".indexOf(it) }; return { p, m -> if (abs(p[m.from]) in k && m.to in q) v else 0.0 } }
    fun lines(files: String, v: Double = .8): Serves = { p, m -> if (abs(p[m.from]) in R..Q && "abcdefgh"[file(m.to)] in files && file(m.from) != file(m.to)) v else 0.0 }
    fun swap(kinds: String, v: Double = 1.0): Serves = swaps(kinds, v)
    /** Brings one more piece or pawn to bear on a square. */
    fun cover(vararg n: String, v: Double = .6): Serves { val q = n.map { s(it) }; return { p, m -> covers(p, m, q, v) } }

    fun idea(key: String, mine: Boolean, attack: Boolean, name: String, why: String, how: String, weight: Double = 1.0, answers: String = "", squares: String = "", arrows: String = "", lever: String? = null, goal: Serves? = null, serves: List<Serves>): Idea? {
        val w = h == mine; if (lever != null && !can(mine, lever)) return null
        return Idea(key, w, attack, t(name), t(why), t(how), weight, answers.split(' ').filter { it.isNotEmpty() }.toSet(),
            arrows.split(' ').filter { it.isNotEmpty() }.map { Move(s(it.take(2)), s(it.drop(2))) }, squares.split(' ').filter { it.isNotEmpty() }.map { s(it) }, lever?.let { s(it) }, goal ?: lever?.let { pawn(it) }, best(serves))
    }
    /** Can the pawn break still happen: a pawn on that file behind the square, nothing of ours on it? */
    fun can(mine: Boolean, to: String): Boolean { val w = h == mine; val c = a.camp(w); val q = s(to); return c.pawns.any { file(it) == file(q) && rank(it, w) < rank(q, w) } && c.pawns.none { it == q } }
}

internal fun best(x: List<Serves>): Serves = { p, m -> x.maxOfOrNull { it(p, m) } ?: 0.0 }
internal fun covers(p: Position, m: Move, q: List<Int>, v: Double): Double { val n = p.play(m); return if (q.any { s -> s == m.to || s in n.hits(m.to) && s !in p.hits(m.from) }) v else 0.0 }
internal val WORTH = intArrayOf(0, 1, 3, 3, 5, 9, 99)
/** A move that trades like for like. */
internal fun swaps(kinds: String, v: Double = 1.0): Serves = { p, m -> val x = abs(p[m.from]); val y = abs(p[m.to]); if (y != 0 && WORTH[x] == WORTH[y] && " PNBRQK"[x] in kinds) v else 0.0 }

object Structures {
    fun of(a: Anatomy): Structure? { for (f in ALL) for (h in listOf(true, false)) f(Kit(a, h))?.let { return it }; return null }

    private fun Kit.make(name: String, meaning: String, squares: String, vararg ideas: Idea?) = Structure(name, t(meaning), squares.split(' ').map { s(it) }.filter { abs(p[it]) == P }, ideas.filterNotNull())

    private val ALL: List<(Kit) -> Structure?> = listOf(
        ::stonewall, ::french, ::king, ::locked, ::benoni, ::maroczy, ::boleslavsky, ::scheveningen, ::sicilian, ::hanging, ::isolani, ::carlsbad,
        ::tension, ::italian, ::closedSicilian, ::space, ::bigCentre, ::philidor, ::cFile, ::exchange, ::queensPawn, ::dFile, ::open,
    )

    private fun isolani(k: Kit): Structure? = with(k) {
        if (!(has("d4") && none('c') && none('e') && foeNone('d') && (!foeNone('e') || !foeNone('c')))) return null
        make("Isolated queen’s pawn", "{+}’s pawn on {d4} has no neighbours. With pieces on the board it is a strength: it holds {e5} and {c5} and leaves open lines beside it. As pieces come off it turns into a target. So {+} needs activity now, and {-} is happy to trade.", "d4",
            idea("iqp-attack", true, true, "Attack the king while the pieces are still on", "The d-pawn gives a knight a home on {e5}, and {+}’s pieces have more room than {-}’s. That edge disappears with every trade.", "Knight to {e5}, queen and bishop lined up against {h7}, rooks to {e1} and {d1}, then a rook across the third rank.", if (a.queensOn && me.minors.size >= 2) 1.1 else .3, squares = "e5", serves = listOf(go("N", "e5"), go("B", "c2", "b1", "g5", "d3"), go("Q", "d3", "e4", "h5"), go("R", "e1", "e3", "d3", "h3", "g3"))),
            idea("iqp-break", true, true, "Break with {d5}", "One push turns the weak pawn into open lines for pieces that are already active.", "Count what each side has aimed at {d5}. Push when {-}’s pieces are badly placed for an open centre, or when the {e6} pawn is pinned.", 1.0, lever = "d5", serves = listOf(pawn("d5"), cover("d5", v = .4))),
            idea("iqp-keep", true, false, "Keep the pieces on and guard {d4} actively", "Each minor piece that leaves makes the pawn weaker and the attack thinner.", "Protect the pawn from squares that also do something else, such as {f3}, {e3} and {d1}. Do not tie the queen to it.", 1.0, "iqp-press iqp-block target", "d4", serves = listOf(go("N", "f3", "e2"), go("B", "e3"), go("R", "d1"), cover("d4", v = .7))),
            idea("iqp-block", false, false, "Blockade {d5}, then trade minor pieces", "A piece on {d5} stops the pawn from ever opening the game, and each trade takes an attacker away.", "A knight on {d5} is ideal. Offer exchanges, above all of the pieces that aim at the king.", 1.1, "iqp-attack iqp-break", "d5", serves = listOf(go("NB", "d5"), go("N", "b4", "e7", "b6", "f6", v = .6), swap("NBQR"), cover("d5", v = .6))),
            idea("iqp-press", false, true, "Besiege the pawn on {d4}", "It cannot be protected by a pawn, so {+}’s pieces end up tied to it.", "Blockade first. Then rooks to the d-file, and a queen or knight to add weight, until {+} runs out of defenders.", 1.0, squares = "d4", serves = listOf(lines("d"), go("B", "f6"), go("N", "f5", "c6"), go("Q", "b6", "d6", "d7"), cover("d4", v = .7)))) }

    private fun hanging(k: Kit): Structure? = with(k) {
        if (!(has("c4", "d4") && none('b') && none('e') && foeNone('d') && foeNone('c'))) return null
        make("Hanging pawns", "{+}’s pawns on {c4} and {d4} stand side by side with no pawn behind them. Together they control {c5}, {d5} and {e5} and cramp {-}. If one is forced forward, the other is left weak and the square beside it falls to {-}.", "c4 d4",
            idea("hang-break", true, true, "Push {d5} at the right moment", "The pair is worth most when it advances with tempo and opens lines for the bishops.", "Put rooks behind the pawns and a knight on {e5}. Push when {-} cannot simply take and blockade.", 1.1, lever = "d5", serves = listOf(pawn("d5"), go("N", "e5"), lines("cd", .5), cover("d5", v = .4))),
            idea("hang-hold", true, false, "Keep the two pawns level", "Side by side they protect the squares in front of each other. Apart, both are weak.", "Rooks on {c1} and {d1}, knight on {f3}. Answer pressure with activity, not with a forced push.", .9, "hang-press", serves = listOf(go("R", "c1", "d1"), go("N", "f3"), cover("c4", "d4"))),
            idea("hang-press", false, true, "Force one of them to step forward", "Pressure makes {+} choose between passive defence and an advance that leaves a hole.", "Rooks to the c- and d-files, then hit the pair with {b5} or {e5}. When one pawn moves, blockade it at once.", 1.1, lever = if (can(false, "e5")) "e5" else if (can(false, "b5")) "b5" else null, serves = listOf(lines("cd"), pawn("b5", "e5"), cover("c4", "d4"))),
            idea("hang-trade", false, false, "Trade the attacking pieces", "{+}’s space only matters with pieces to use it. In an endgame the two pawns are simply targets.", "Exchange knights and the bishop that looks at the king first.", .9, "hang-break", serves = listOf(swap("NBQ"), cover("d5"))))  }

    private fun carlsbad(k: Kit): Structure? = with(k) {
        if (!(has("d4") && none('c') && foe("d5") && foeAny("c6", "c7") && foeNone('e') && !none('b') && !none('e'))) return null
        make("Carlsbad", "{+} has two queenside pawns against three, {-} has the half-open e-file. {+}’s natural play is on the queenside, where two pawns can make three weak. {-}’s is on the kingside, using the square {e4}.", "d4 d5 c6 c7",
            idea("minority", true, true, "Minority attack: {b4} and {b5}", "Two pawns go to war with three. After the exchange on {c6}, {-} is left with a backward pawn on the half-open c-file.", "Rook to {b1}, pawn to {b4}, then {b5}. Follow with rooks on the c-file and a knight heading for {c5}.", 1.2, lever = "b5", squares = "c6", serves = listOf(pawn("b4", "b5"), pawn("a4", "a3", v = .5), go("R", "b1", "c1", v = .7), go("N", "a4", "c5", v = .7))),
            idea("carl-centre", true, true, "Build up {e4}", "{+} has the extra pawn in the centre. If it gets to {e4} safely, {-}’s pieces are pushed back.", "Pawn to {f3}, knight to {e2}, rooks behind, and only then {e4}.", if (can(true, "e4")) .9 else .2, lever = "e4", serves = listOf(pawn("e4"), pawn("f3", v = .8), go("N", "e2", v = .5), go("R", "e1", v = .5))),
            idea("carl-guard", true, false, "Blunt the kingside play and keep {e4} covered", "{-}’s attack needs the square {e4} and the {light}-squared bishop. Take one of them away and it runs out of steam.", "Trade {light}-squared bishops or a knight that lands on {e4}, and keep the pawn cover in front of the king unmoved unless it must move.", .9, "carl-king", serves = listOf(swap("NB"), cover("e4"), pawn("f3", v = .7))),
            idea("carl-king", false, true, "Knight to {e4} and play against the king", "While {+} is busy on the queenside, {-} has the half-open e-file and a protected post on {e4}.", "Knight to {e4}, rook to {e8} and on to {e6}, bishop towards {d6}. The pawn on {f7} can follow to {f5}.", 1.1, squares = "e4", goal = go("N", "e4"), serves = listOf(go("N", "e4"), go("R", "e8", "e6", "g6", "h6"), go("B", "d6", "g4", v = .7), pawn("f5", "g5", "h5"), go("Q", "f6", "h4", "g5", v = .7))),
            idea("carl-stop", false, false, "Meet {b5} on your own terms", "The minority attack only works if {-} waits for it.", "Either slow it with {a5} or {a6}, or play {b5} first and bring a knight to {c4}. If {+} gets {b5} in, answer with {c5} when it can be done safely.", 1.0, "minority", serves = listOf(pawn("a5", "a6", "b5", "c5"), go("N", "c4", "b6", "d6", v = .8), swap("B", .6)))) }

    private fun space(k: Kit): Structure? = with(k) {
        if (!(has("d4") && foeNone('d') && foeAny("e6", "e7") && foeAny("c6", "c7") && none('e') )) return null
        make("Space with {d4} against a compact wall".let { t(it) }, "{+}’s pawn on {d4} takes more of the centre. {-} has no weaknesses but less room, and needs {c5} or {e5} to breathe. The whole fight is about whether one of those breaks works.", "d4 c6 c7 e6 e7",
            idea("space-squeeze", true, true, "Use the space: knight to {e5} and a well-timed {d5}", "More room means pieces can switch sides faster than {-} can follow.", "Centralise the rooks, plant a knight on {e5}, and keep {d5} in reserve for the moment {-}’s pieces are out of step.", 1.0, lever = "d5", squares = "e5", serves = listOf(go("N", "e5"), pawn("d5", "c4"), go("R", "d1", "e1", v = .6), go("B", "f4", "d3", v = .4))),
            idea("space-clamp", true, false, "Keep {c5} and {e5} under control, and avoid trades", "{-} solves every problem with one clean pawn break or two exchanges.", "Count defenders of both squares before every quiet move. If the break comes, be ready to take and use the open file first.", 1.0, "space-free", serves = listOf(cover("c5", "e5"))),
            idea("space-free", false, true, "Free the position with {c5}" + if (can(false, "e5")) " or {e5}" else "", "One exchange in the centre gives {-}’s pieces squares and removes the pawn that cramps them.", "Prepare it with a rook on {c8} or {d8} and a knight on {d7}. It should come before {+} has every piece in place.", 1.2, lever = if (can(false, "c5")) "c5" else "e5", serves = listOf(pawn("c5", "e5"), pawn("b6", v = .4), go("R", "c8", "d8", v = .5), go("N", "d7", v = .5))),
            idea("space-trade", false, false, "Trade pieces to ease the cramp", "With less room, two pieces often want the same square. Each exchange solves that.", "Offer knights and {light}-squared bishops first. Keep the pieces that guard {d5} and {e5}.", 1.0, "space-squeeze", serves = listOf(swap("NBQR"), cover("d5", "e5", v = .5), go("N", "d5", v = .7)))) }

    private fun bigCentre(k: Kit): Structure? = with(k) {
        if (!(has("d4", "e4") && foeNone('d') && !foe("e5"))) return null
        make("Classical centre", "{+} owns the centre with pawns on {d4} and {e4}. They take squares from every {-} piece, but they also have to be held. {-} let them come in order to attack them.", "d4 e4",
            idea("cen-push", true, true, "Advance in the centre at the right moment", "A pawn centre wins by moving: each step drives a piece back or opens a line.", "Finish development behind it, rooks to {d1} and {e1}. Push {d5} when it gains time, or {e5} when it clears {e4} and the diagonal for an attack.", 1.1, lever = "d5", serves = listOf(pawn("d5", "e5", "f4"), go("R", "d1", "e1", v = .6), go("B", "d3", "c4", v = .4))),
            idea("cen-hold", true, false, "Support {d4} with pieces that do not get in the way", "If {d4} falls or is forced forward too early, the centre turns into a set of weak pawns.", "Bishop to {e3}, knight to {e2} or {f3}, rook to {d1}. Keep both pawns level.", .9, "cen-hit", serves = listOf(go("B", "e3"), go("N", "e2", "f3"), go("R", "d1"), cover("d4", "e4"), pawn("c3", v = .7))),
            idea("cen-hit", false, true, "Strike at {d4} with {c5} or {e5}", "A big centre must be attacked before it is supported, or it simply rolls forward.", "Aim the bishop, knight and a rook at {d4}, then play {c5} or {e5}. Exchange on {d4} only when it brings another attacker in.", 1.2, lever = if (can(false, "c5")) "c5" else "e5", squares = "d4", serves = listOf(pawn("c5", "e5"), go("N", "c6"), go("B", "g7", "g4", v = .7), lines("d", .7), cover("d4"))),
            idea("cen-block", false, false, "Trade minor pieces and blockade the pawns", "With fewer pieces, the centre has less behind it and becomes something to attack.", "Exchange the knight on {f3} and the bishop on {e3}, the two natural defenders of {d4}. If {d5} comes, put a piece in front of it on {d6}.", .9, "cen-push", serves = listOf(swap("NBQ"), go("NB", "d6", "e5", "c4", v = .7), cover("d5", v = .5)))) }

    private fun french(k: Kit): Structure? = with(k) {
        if (!(has("e5") && foe("d5", "e6") && !foeNone('f'))) return null
        val chain = has("d4")
        make(if (chain) "Advance chain, {d4}–{e5}".let { t(it) } else "Advanced pawn on {e5}".let { t(it) }, "The pawn on {e5} takes {f6} from {-}’s knight and gives {+} room on the kingside. {-}’s room is on the queenside. " + (if (chain) "A chain is attacked at its base, so {-} looks at {d4}. " else "With no pawn on {d4}, the one on {e5} needs pieces to hold it. ") + "The bishop shut in behind {e6} is {-}’s standing problem.", "d4 e5 d5 e6",
            idea("fr-king", true, true, "Play on the kingside, where the chain points", "The {e5} pawn keeps defenders away from {f6} and {h7}, and {+}’s pieces get there faster.", "Bishop to {d3}, queen to {g4} or {h5}, knight towards {f4} or {g5}. The pawn on {h2} can join in with {h4} and {h5}.", if (foe.kingWing == 1 || !foe.castled) 1.1 else .6, serves = listOf(go("Q", "g4", "h5", "h3", "g3", "f3"), go("B", "d3", "g5", "h6", v = .8), go("N", "g5", "f4", "h5", "h4", "g3"), pawn("h4", "h5", "g4", v = .8), go("R", "f3", "g3", "h3"))),
            if (can(true, "f5")) idea("fr-f5", true, true, "Open lines with {f4} and {f5}", "{f5} hits {e6}, the pawn that holds {-}’s position together.", "Get the pawn to {f4} first. Then count who controls {f5}: {-} will try to stop it there with a pawn or a knight.", .9, lever = "f5", serves = listOf(pawn("f5"), pawn("f4", "g4", v = .7), cover("f5", v = .4))) else null,
            idea("fr-hold", true, false, if (chain) "Hold {d4}, the base of the chain" else "Keep control of {d4} and protect {e5}", if (chain) "If {d4} falls, {e5} falls next." else "{+}’s space lasts only as long as the pawn on {e5} does.", if (chain) "Pawn to {c3}, knight to {f3}, and a bishop or second knight behind them. If {-} takes on {d4}, take back with a piece when it wins a good square." else "Knight to {f3}, bishop or queen behind {e5}, and a piece on {d4} as a blockader.", 1.0, "fr-c5 fr-f6", serves = listOf(pawn("c3"), go("N", "f3", "e2", "b3", "d4"), go("B", "e3", "f4", "d4"), cover("d4", "e5"))),
            if (chain && can(false, "c5")) idea("fr-c5", false, true, "Attack the base of the chain with {c5}", "The chain cannot be broken at its head, so {-} undermines it from below.", "Pawn to {c5}, knight to {c6}, queen to {b6}, and a knight to {f5} if it can get there. All of them look at {d4}.", 1.2, lever = "c5", squares = "d4", serves = listOf(pawn("c5"), go("N", "c6", "f5", "e7"), go("Q", "b6"), lines("c", .7), cover("d4")))
            else idea("fr-c", false, true, "Play on the queenside and the c-file", "{-}’s pawns point towards the queenside, so that is where the pieces have room.", "Rook to {c8}, knight towards {c4} or {d4}, pawns to {a6} and {b5}.", 1.0, serves = listOf(lines("c"), pawn("a6", "a5", "b5", "b4"), go("N", "c6", "a5", "c4", "b6", "f5"), go("Q", "b6", "a5"), cover("d4"))),
            if (can(false, "f6")) idea("fr-f6", false, true, "Hit the head of the chain with {f6}", "Exchanging on {e5} opens the f-file and gives the knight its square back. The price is a weaker {e6}.", "Play it when {e6} is protected enough, and not while {+} has pieces ready to jump at the king.", .8, lever = "f6", serves = listOf(pawn("f6"), go("R", "f8", v = .6), cover("e5", v = .5))) else null,
            if (foe.bishops.any { a.cage(it).size >= 2 }) idea("fr-bishop", false, false, "Trade off or free the bad bishop", "The bishop behind {e6} does nothing for most of the game. Its exchange also removes a {+} attacker.", "Bishop to {d7} and {b5}, or pawn to {b6} and bishop to {a6}.", 1.0, "fr-king fr-f5", serves = listOf(swap("B"), go("B", "d7", "b5", "a6", "e8", "h5", "g6"), pawn("b6", v = .6)))
            else idea("fr-guard", false, false, "Keep {f5} and {h7} covered", "Those are the two squares every attack here runs through.", "Meet {f4} with {f5} if it can be done safely, and keep a knight near {f8} or {g6}.", .9, "fr-king fr-f5", serves = listOf(pawn("f5", "h6", "g6", v = .7), go("N", "f5", "g6", "f8"), swap("BQ"), cover("f5", "h7"))))  }

    private fun king(k: Kit): Structure? = with(k) {
        if (!(has("d5", "e4") && foe("d6", "e5") && !foe("c5"))) return null
        make("King’s Indian chain", "The centre is locked, so nobody can be punished there for attacking on the side. {+}’s chain points to the queenside, {-}’s to the kingside. It is a race: {+} plays for the c-file, {-} plays for the king.", "d5 e4 d6 e5",
            idea("kid-c5", true, true, "Open the queenside with {c5}", "The base of {-}’s chain is {d6}. Once the c-file opens, {+}’s rooks get into {c7}.", "Pawns to {c4} and {b4}, then {c5}. Exchange on {d6} and use the c-file, with a knight aiming at {b5}.", 1.2, lever = "c5", squares = "d6 c7", serves = listOf(pawn("c5", "b4", "c4"), pawn("a4", "b3", "a3", v = .5), lines("cb", .7), go("N", "d3", "b5", "c4", v = .8))),
            idea("kid-f5", false, true, if (can(false, "f5")) "Storm the kingside with {f5}" else "Keep the kingside storm rolling", "It is slower to arrive than {+}’s play, but it ends at the king, so it counts for more if it gets there.", if (can(false, "f5")) "Move the knight out of the way of the f-pawn and play {f5}. Then choose between keeping the tension and {f4} followed by {g5} and {g4}." else "Pawns to {g5}, {h5} and {g4}. The rook swings to {g8} or {g7}, and a knight goes to {g6} and {h4}. Every move counts, so do not stop to defend what does not matter.", 1.2, lever = if (can(false, "f5")) "f5" else null, serves = listOf(pawn("f5", "f4", "g5", "g4", "h5"), go("N", "e8", "h5", "d7", "g6", "f6", "h7", v = .6), go("R", "f7", "g7", "f6", v = .8), go("B", "f6", "h6", v = .4))),
            idea("kid-hold", true, false, "Slow the kingside pawns without stopping your own play", "{+} usually wins the race if the attack is delayed by two or three moves.", "Pawn to {f3}, keep {g4} covered, and move the king or bring a knight to {f2} only when needed. Exchanging on {f5} gives {-}’s pieces the square {e4} to fight for.", .9, "kid-f5", serves = listOf(pawn("f3", "h3", "g4", "g3", v = .8), go("N", "f2", "e1", "d3", "g3", v = .7), cover("g4", "f5"), swap("B", .8), go("K", "h1", v = .5))),
            idea("kid-dark", false, false, "Slow the queenside with {a5} and a knight on {c5}", "Every move {+} spends preparing {c5} is a move for the attack on the other side.", "Pawn to {a5} makes {b4} harder. A knight on {c5} blocks the file and hits {e4}. Do not open lines there yourself.", .9, "kid-c5", serves = listOf(pawn("a5", "b6", "c6", v = .8), go("N", "c5", "a6", "d7"), cover("c5", v = .5)))) }

    private fun locked(k: Kit): Structure? = with(k) {
        if (!(has("d5", "e4") && foe("d6", "e5", "c5"))) return null
        make("Fully locked centre", "Both chains are fixed from {c5} to {e5}. Play happens only on the wings, and only through pawn breaks. Pieces have time to regroup, so a plan matters more than a tempo.", "d5 e4 d6 e5 c5",
            idea("lock-b4", true, true, "Open the queenside with {b4}", "It is the only way to reach the base of {-}’s chain.", "Pawn to {a3}, rook to {b1}, then {b4}. Open the file only when a rook is ready to take it.", 1.1, lever = "b4", serves = listOf(pawn("b4", "a3", "a4", "b5"), go("R", "b1", "a1", v = .7), go("N", "c2", "d3", v = .5))),
            if (can(true, "f4")) idea("lock-f4", true, true, "Or open the kingside with {f4}", "{+} can choose the wing, which is the point of having more space.", "Prepare it with {g3}. After the exchange, watch the square {e5}: it must not become a home for a {-} knight.", .8, lever = "f4", serves = listOf(pawn("f4"), pawn("g3", "g4", v = .6), cover("f4", v = .4))) else null,
            idea("lock-f5", false, true, "Break with {f5}", "It is {-}’s one active break, and it points at the king.", "Pawn to {g6}, move the knight aside, then {f5}. Be ready to take back with the pawn to keep {e4} under fire.", 1.1, lever = "f5", serves = listOf(pawn("f5", "g6", "g5", "h5"), go("N", "e8", "g7", "h5", "d7", v = .6), go("R", "f8", v = .5))),
            idea("lock-cover", true, false, "Keep {f5} and {g4} under control", "Without {f5}, {-} has no play at all.", "Knight to {g3}, bishop on the {c8}–{h3} diagonal, and {h3} or {g4} in reserve.", .9, "lock-f5", serves = listOf(go("N", "g3", "e3", "h4"), go("B", "d3", "g4", "h3"), pawn("g4", "h3", "f3"), cover("f5", "g4"))),
            idea("lock-trade", false, false, "Trade the bad {dark}-squared bishop and hold the queenside", "Behind a fixed chain, {-}’s {dark}-squared bishop has nothing to look at.", "Bishop to {g5} or {h6} to exchange it. On the queenside, answer {b4} with {b6} and keep files closed.", .9, "lock-b4 lock-f4", serves = listOf(swap("B"), go("B", "g5", "h6", "d8"), pawn("b6", "a5", "a6"), go("N", "a6", "d7", v = .5)))) }

    private fun benoni(k: Kit): Structure? = with(k) {
        if (!(has("d5") && foe("d6", "c5") && foeNone('e'))) return null
        make("Benoni", "{+} has the extra pawn in the centre, {-} the extra pawn on the queenside. {+}’s pawn on {d5} gains space and makes {d6} a lasting target. {-} gets the half-open e-file and active play to make up for it.", "d5 d6 c5 e4",
            idea("ben-e5", true, true, "Break with {e5}", "It opens the centre where {+} has the majority, and uncovers the weakness on {d6}.", "Pieces to {f3}, {e1} and {f4} behind it. A knight on {c4} hits {d6} at the same time.", if (has("e4")) 1.2 else .6, lever = "e5", squares = "d6", serves = listOf(pawn("e5", "f4"), go("N", "c4", "f3", "d2", "b5", v = .8), go("B", "f4", "g3", v = .8), go("R", "e1", v = .7), cover("e5", "d6", v = .5))),
            idea("ben-b5", false, true, "Roll the queenside pawns with {b5}", "Three against two there makes a passed pawn in the long run, and chases the knight off {c3} on the way.", "Pawn to {a6}, rook to {b8}, then {b5}. {c4} can follow to give a knight {c5} and {d3}.", 1.2, lever = "b5", serves = listOf(pawn("b5", "a6", "c4", "b4", "b6"), go("R", "b8", v = .8), go("N", "a6", "c7", "d7", "c5", v = .6), go("B", "d7", "a6", v = .4))),
            idea("ben-a4", true, false, "Hold up {b5} with {a4}", "If {-}’s majority does not move, {-} has only a weak pawn on {d6}.", "Pawn to {a4}, knight to {c4} by way of {d2}. Accept a hole on {b4} as the price.", 1.0, "ben-b5", serves = listOf(pawn("a4", "b3"), go("N", "c4", "d2", "b5"), cover("b5"))),
            idea("ben-e", false, false, "Use the e-file and keep {e5} blocked", "As long as {e4} is under fire, {+} cannot play {e5} comfortably.", "Rook to {e8}, bishop on the long diagonal, and a knight ready to land on {e5}.", 1.0, "ben-e5", "e5", serves = listOf(go("R", "e8"), go("B", "g7", "f6", v = .7), go("N", "e5", "d7", "h5"), cover("e5", "e4"), swap("B", .6)))) }

    private fun maroczy(k: Kit): Structure? = with(k) {
        if (!(has("c4", "e4") && none('d') && foeNone('c') && foeAny("d6", "d7"))) return null
        val hog = foe("d6") && foeAny("e6")
        val brk = listOf("b5", "d5", "f5").firstOrNull { can(false, it) }
        make(if (hog) "Hedgehog" else "Maróczy bind", "{+}’s pawns on {c4} and {e4} hold {d5} and {b5}, so {-} has less room. {-}’s position has no real weakness, though, and behind it there are breaks waiting. {+} must improve without allowing one.", "c4 e4 d6 e6",
            idea("mar-squeeze", true, true, "Squeeze with a knight on {d5}", "From {d5} a knight cuts {-}’s position in two. If {-} takes it, {+} gets a half-open file and even more space.", "Knight to {d5}, rooks to {c1} and {d1}. On the queenside, {b4} and {c5} open the game when everything is ready.", 1.1, squares = "d5", lever = if (can(true, "c5")) "c5" else null, serves = listOf(go("N", "d5"), pawn("c5", "b4", "f4", v = .8), go("R", "d1", "c1", v = .6), cover("d5", v = .4))),
            idea("mar-hold", true, false, "Keep {b5} and {d5} covered, and keep the pieces on", "Space helps only while {-}’s pieces are in each other’s way.", "Pawns to {b3} and {f3} make {c4} and {e4} solid. Step away from exchanges that free {-}.", 1.0, "mar-break", serves = listOf(pawn("b3", "f3", "a4"), cover("b5", "d5"), go("B", "e3", "e2", v = .5))),
            idea("mar-break", false, true, if (brk == null) "Look for activity against {c4} and {e4}" else "Wait for the moment to break with {$brk}", "One good break takes the whole bind apart and turns {c4} and {e4} into targets.", "Coil behind the third rank, rooks on {c8} and {e8}. Strike when {+} has moved a piece away from the square that matters.", 1.1, lever = brk, serves = listOf(pawn("b5", "d5", "f5"), pawn("a6", "b6", "e6", v = .5), go("R", "c8", "b8", "e8", v = .6), go("Q", "a5", "b6", v = .5))),
            idea("mar-trade", false, false, "Trade minor pieces and take {c5}", "Two exchanges are usually enough for {-} to have room for what is left.", "Knight to {c5} by way of {d7}, held by {a5}. Exchange knights on {d4} when offered.", 1.0, "mar-squeeze", "c5", serves = listOf(swap("NB"), go("N", "c5", "d7", "e5"), pawn("a5", v = .8), cover("d5", v = .5)))) }

    private fun Kit.cPlay(why: String = "The half-open c-file is {-}’s by right, and it points at {c2} and {c3}.") =
        idea("sic-c", false, true, "Queenside play down the c-file", why, "Rook to {c8}, pawns to {a6} and {b5}, knight towards {c4}. The thrust {b4} chases the knight that protects {e4}. A rook sacrifice on {c3} is part of the toolkit.", 1.1, squares = "c3 c4", serves = listOf(go("R", "c8", "b8", "c4"), pawn("b5", "b4", "a6", "a5"), go("N", "c4", "a5", "b6", "e5", "d7", "c5", v = .8), go("Q", "c7", "a5", "b6", v = .6), go("B", "b7", "e6", v = .4)))

    private fun scheveningen(k: Kit): Structure? = with(k) {
        if (!(has("e4") && none('d') && foe("d6", "e6") && foeNone('c'))) return null
        make("Open Sicilian, small centre", "{-}’s pawns on {d6} and {e6} give nothing away and cover {d5} and {f5}. {+} has more space and a lead in time, {-} has the c-file and the better long-term structure. So {+} must use the time, and {-} must survive it.", "e4 d6 e6",
            idea("sch-king", true, true, "Advance the kingside pawns", "{+} has more room there, and an endgame usually favours {-}.", "{f4} or {g4} first, then {f5} or {g5} to drive away the knight that guards the king.", 1.2, lever = if (can(true, "f5")) "f5" else null, serves = listOf(pawn("f4", "f5", "g4", "g5", "h4", "h5", "e5"), go("Q", "f3", "g3", "h5", "e1", v = .7), go("R", "f3", "g1", "h1", v = .5), go("B", "d3", v = .4))),
            idea("sch-e5", true, true, "Break with {e5}", "It removes the knight from {f6}, and with it the king’s best defender.", "Support it with {f4} and a rook on {e1}. Check what opens up against {+} first.", .9, lever = "e5", serves = listOf(pawn("e5"), pawn("f4", v = .7), go("R", "e1", "d1", v = .6))),
            idea("sic-hold", true, false, "Keep {e4} and {c3} solid", "{-}’s counterplay nearly always starts by removing the knight on {c3}.", "Pawn to {a3} or {a4}, king to {b1} if castled long, and a rook or bishop behind {e4}.", .9, "sic-c sic-d5", serves = listOf(pawn("a3", "a4", "f3", "b3"), go("K", "b1", "h1"), go("B", "f3", v = .6), go("R", "e1", v = .6), cover("e4", "d5"))),
            cPlay(),
            idea("sic-d5", false, false, "Answer the flank attack in the centre with {d5}", "A pawn storm leaves {+}’s own king and centre thin. Opening the middle punishes that.", "Keep {d5} prepared at all times. Play it when {+} has just spent a move on the wing.", 1.1, "sch-king sch-e5", lever = "d5", serves = listOf(pawn("d5"), cover("d5"), go("R", "d8", "e8", v = .5), swap("NB", .6)))) }

    private fun boleslavsky(k: Kit): Structure? = with(k) {
        if (!(has("e4") && none('d') && foe("d6", "e5") && foeNone('c'))) return null
        make("Sicilian with {e5}: the hole on {d5}".let { t(it) }, "{-} took space with {e5} and accepted a backward pawn on {d6} and a hole on {d5}. The bet is that active pieces and the c-file matter more. If {+} gets a knight to {d5} that cannot be exchanged, the bet is lost.", "e4 d6 e5",
            idea("bol-d5", true, true, if (abs(p[s("d5")]) in N..B) "Keep the grip on {d5}" else "Win the square {d5}", "A piece there cannot be driven off by a pawn and blocks the weak {d6} pawn for good.", "Remove the defenders of {d5} one by one: bishop to {g5} to take on {f6}, then a knight lands. Trade the {light}-squared bishops, keep the knight.", 1.2, squares = "d5", goal = go("NB", "d5"), serves = listOf(go("N", "d5", "c3", "e3", "f1", "c2", "b4", v = 1.0), go("B", "g5", "c4", "b3", v = .7), swap("B"), cover("d5"), lines("d", .6))),
            idea("bol-hold", true, false, "Restrain {b5} and {d5}", "{-} needs one of those two pushes. Without them the structure is simply worse.", "Pawn to {a4} against {b5}. Keep one more piece on {d5} than {-} has.", .9, "sic-c bol-free", serves = listOf(pawn("a4", "a3", "b3", "f3"), cover("d5", "b5"))),
            cPlay(),
            if (can(false, "d5")) idea("bol-free", false, true, "Get {d5} in", "It removes the weak pawn and fills the hole in one move.", "Bishop to {e6}, knight and rook behind it. If {+} has to take with the e-pawn, {-}’s pieces come alive.", 1.0, lever = "d5", serves = listOf(pawn("d5"), go("B", "e6", "b7", v = .7), cover("d5"), lines("d", .5))) else null,
            idea("bol-guard", false, false, "Exchange every knight that reaches {d5}", "If {+} has to take back on {d5} with a pawn, the hole is plugged and the d-file is closed.", "Keep a knight on {f6} and a bishop on {e6}. Do not let both be traded for bishops.", 1.0, "bol-d5", "d5", serves = listOf(swap("NB"), go("N", "f6", "e7", "b6", v = .8), go("B", "e6", "b7"), cover("d5")))) }

    private fun sicilian(k: Kit): Structure? = with(k) {
        if (!(has("e4") && none('d') && foeAny("d6", "d7") && foeNone('c') && foeAny("e7"))) return null
        val drag = foe("g6")
        make(if (drag) "Dragon formation" else "Open Sicilian", "{-} gave a wing pawn for a centre pawn. That leaves {-} with more pawns in the middle and the c-file, and {+} with more space and the better squares, above all {d5}." + if (drag) " The bishop on the long diagonal is {-}’s best piece: it defends the king and attacks {b2} at once." else "", "e4 d6 d7 e7 g6",
            if (drag) idea("dra-h", true, true, "Open the h-file and trade the long bishop", "{g6} gives the h-pawn something to hit, and without the bishop the {dark} squares around the king are empty.", "Bishop to {h6} to exchange, pawns to {h4} and {h5}, and a knight to {d5} to remove {f6}.", if (foe.kingWing == 1) 1.2 else .6, lever = "h5", serves = listOf(pawn("h4", "h5", "g4", "f3", "f4", "f5"), go("B", "h6", "e3", "c4", v = .8), go("Q", "d2", "h6", v = .8), go("N", "d5"), swap("B")))
            else idea("sic-space", true, true, "Use the space: knight to {d5}, pawns to {f4} and {f5}", "{+} has more room and is usually ahead in development. Both fade with time.", "Centralise, then choose: a knight on {d5} to force matters, or the f-pawn against the king.", 1.0, squares = "d5", serves = listOf(go("N", "d5", "f5", "b3"), pawn("f4", "f5", "e5", "g4"), go("R", "e1", "d1", "f3", v = .5), go("Q", "d2", "f3", "e2", v = .4))),
            idea("sic-hold", true, false, "Keep {e4} and {c3} solid", "{-}’s counterplay nearly always starts by removing the knight on {c3}.", "Keep {e4} protected twice, and meet {b5} with {a3} or a knight that has somewhere to go.", .9, "sic-c sic-d5", serves = listOf(pawn("a3", "a4", "f3", "b3"), go("K", "b1", "h1"), go("R", "e1", v = .6), cover("e4", "d5"))),
            cPlay(),
            idea("sic-d5", false, false, "Answer pressure with {d5} in the centre", "It frees everything at once and hits {e4} while {+} is looking elsewhere.", "Count the pieces on {d5} on both sides before each quiet move.", 1.0, "dra-h sic-space", lever = "d5", serves = listOf(pawn("d5", "e6"), cover("d5"), swap("NB", .8)))) }

    private fun philidor(k: Kit): Structure? = with(k) {
        if (!(has("e4") && none('d') && foeAny("d6", "d7") && foeNone('e') && !foeNone('c'))) return null
        make("Half-open centre, {e4} against {d6}".let { t(it) }, "{+}’s pawn on {e4} controls {d5} and {f5} and gives a little more space. {-} has the half-open e-file and a clear target on {e4}. {-} is equal the moment {d5} can be played safely.", "e4 d6 d7",
            idea("phi-space", true, true, "Use {d5} and {f5} for knights, then expand with {f4}", "More space means {+} can bring pieces to the kingside faster.", "Rooks to {e1} and {d1}, a knight to {d5} or {f5}. Push {e5} only when it opens lines for more than one piece.", 1.0, lever = if (can(true, "e5")) "e5" else null, squares = "d5 f5", serves = listOf(go("N", "d5", "f5", "f3", "d4", v = .9), pawn("f4", "e5", "f5", "g4"), go("R", "e1", "d1", "e3", v = .6), go("Q", "f3", "d3", "g3", "h5", v = .5))),
            idea("phi-hold", true, false, "Overprotect {e4}", "If {e4} is safe, {-}’s pieces on the e-file have nothing to do.", "Pawn to {f3} or a rook on {e1}. Keep {d5} covered so the freeing push costs something.", .9, "phi-e4", serves = listOf(pawn("f3", v = .9), go("R", "e1"), go("B", "d3", "f3", v = .7), cover("e4", "d5"))),
            idea("phi-e4", false, true, "Pressure {e4} and free the game with {d5}", "{e4} is the only thing {+} has in the centre.", "Rook to {e8}, knight to {c5} or {f6}, bishop on the long diagonal. Then {d5}.", 1.1, lever = "d5", squares = "e4", serves = listOf(go("R", "e8"), go("N", "c5", "f6", "e5"), go("B", "f6", "g7", "b7", "c6", v = .7), pawn("d5", "c6"), cover("e4", "d5"))),
            idea("phi-trade", false, false, "Trade pieces to equalise", "With less space, {-} is helped by every exchange that does not open a file for {+}.", "Trade knights that come to {d5} or {f5}, and offer the bishops.", .9, "phi-space", serves = listOf(swap("NBQR"), cover("d5", "f5", v = .5)))) }

    private fun tension(k: Kit): Structure? = with(k) {
        if (!(has("e4", "d4") && foe("e5", "d6"))) return null
        make("Centre under tension", "{+} has the bigger centre and may take, close it with {d5}, or hold it. {-} holds {e5} and keeps hitting {d4} and {e4}. The side that releases the tension usually does the other a favour, so each side waits for a good reason.", "e4 d4 e5 d6",
            idea("ten-knight", true, true, "Hold the centre and bring the knights to the kingside", "While the centre stands, {-}’s pieces cannot use {d4} or {c5}, and {+} has time to regroup.", "Pawn to {c3}, rook to {e1}, then the knight from {b1} by {d2} and {f1} to {g3} or {e3}, looking at {f5}.", 1.0, squares = "f5", serves = listOf(go("N", "d2", "f1", "g3", "e3", "f5", "h4"), pawn("c3", "h3", v = .7), go("B", "c2", "b3", v = .5), go("R", "e1", v = .8), cover("f5", v = .4))),
            if (can(true, "d5")) idea("ten-d5", true, true, "Gain space with {d5}", "Closing the centre makes {+}’s extra room permanent and shifts play to the queenside.", "Do it with a gain of time, when a {-} knight is on {c6}. Then play for {c5}.", .8, serves = listOf(pawn("d5"), pawn("c4", "b4", "a4", v = .7))) else null,
            idea("ten-hold", true, false, "Support {d4} and {e4} so the tension works for you", "If {+} is forced to take on {e5}, the position goes flat.", "Every natural move can help: {c3}, {h3}, rook to {e1}, bishop to {e3}.", .9, "ten-hit", serves = listOf(pawn("c3", "h3", "f3"), go("R", "e1"), go("B", "e3", "c2"), go("N", "f3", "c3", "d2", v = .6), cover("d4", "e4"))),
            idea("ten-hit", false, true, "Pile up on {d4} and {e4}", "{+}’s centre only becomes an advantage if it never has to react.", "Bishop to {g4} or {b6}, rook to {e8}, {c5} when possible. Exchange on {d4} at the moment it opens the e-file for {-}.", 1.1, squares = "d4 e4", lever = if (can(false, "c5")) "c5" else null, serves = listOf(pawn("c5", "d5", "d4", "b5", v = .9), go("B", "g4", "b6", "b7", "f6", "g7", v = .7), go("R", "e8"), go("N", "c6", "a5", "c4", "g6", v = .6), cover("d4", "e4"))),
            idea("ten-keep", false, false, "Hold {e5} and wait", "{e5} is {-}’s share of the centre. Giving it up hands {+} {d4} and {e4} for free.", "Protect it with a knight on {c6} or {d7}, a bishop or a rook, and keep {f5} covered by a pawn on {g6} or the {light}-squared bishop.", .9, "ten-knight ten-d5", serves = listOf(cover("e5", "f5"), pawn("g6", "h6", "c6", "a5", v = .6), go("B", "f8", "e6", "d7", v = .6), go("N", "d7", "f8", "g6", v = .7)))) }

    private fun italian(k: Kit): Structure? = with(k) {
        if (!(has("e4", "d3") && foe("e5", "d6"))) return null
        fun Kit.half(): List<Idea> = listOfNotNull(
            idea("ita-d4", true, true, "Prepare {d4}", "It is the move that claims the centre. Until someone gets it in, the position stays level.", "Pawn to {c3}, rook to {e1}, and only then {d4}, so that a pawn can take back.", 1.1, lever = "d4", serves = listOf(pawn("d4"), pawn("c3", v = .8), go("R", "e1", v = .6), cover("d4", v = .4))),
            idea("ita-f5", true, true, "Bring a knight to {f5}", "With the centre quiet there is time for a long manoeuvre, and {f5} looks straight at {g7}.", "From {b1}: {d2}, {f1}, {g3} or {e3}, and on to {f5}. The other knight can go by {h4}.", .9, squares = "f5", goal = go("N", "f5"), serves = listOf(go("N", "d2", "f1", "g3", "e3", "f5", "h4", "e2"), pawn("h3", "g4", v = .5))),
            idea("ita-hold", true, false, "Cover {f4} and {d4} and keep the king’s cover intact", "{-} wants the mirror image: {d5} in the centre or a knight on {f4}.", "Pawn to {h3} stops the pin from {g4}. Exchange the bishop that looks at {f2} with {e3} when it suits you. Pawn to {a4} gains room without risk.", .9, "ita-d4 ita-f5", serves = listOf(pawn("h3", "a4", "g3", v = .7), go("B", "e3", "b3", "a2", "c2", v = .8), swap("B"), cover("f4", "d5"))))
        Structure("Slow centre, pawns on d3 and d6", "Both sides have kept the centre small, so nothing is forced and nobody is better yet. Plans matter more than calculation: who gets the d-pawn to the fourth rank safely, and whose knight reaches the far side first.", listOf("e4", "d3", "e5", "d6").map { s(it) },
            Kit(a, true).half() + Kit(a, false).half()) }

    private fun closedSicilian(k: Kit): Structure? = with(k) {
        if (!(has("e4", "d3") && foe("c5", "d6"))) return null
        make("Closed centre with wing play", "{+} has the kingside and {-} the queenside. The centre is quiet enough for both to advance pawns in front of their pieces. The square {d4} belongs to {-}, and {+} must live with that.", "e4 d3 c5 d6",
            idea("cls-king", true, true, "Kingside pawn storm with {f4} and {f5}", "{+}’s pawns and pieces already face that way, and {-} cannot easily open the centre.", "{f4}, then {g4} and {f5}. Bishop to {e3} and queen to {d2} to trade the defender on {g7}.", 1.1, lever = if (can(true, "f5")) "f5" else null, serves = listOf(pawn("f4", "f5", "g4", "g5", "h3", "h4"), go("B", "e3", "h6", v = .7), go("Q", "d2", "e1", "h4", "g4", v = .7), go("N", "h4", "f3", "h5", "g3", "e2", v = .5), go("R", "f3", "h3", v = .6))),
            idea("cls-hold", true, false, "Limit {d4} and slow the queenside pawns", "{-}’s knight on {d4} holds the queenside play together.", "Pawn to {c3} to chase the knight, or trade it. Pawn to {a3} and rook to {b1} buy time.", .9, "cls-b5", serves = listOf(pawn("c3", "a3", "a4", "b3"), go("R", "b1", v = .7), swap("NB"), cover("d4"))),
            idea("cls-b5", false, true, "Advance with {b5} and {b4}", "The bishop on the long diagonal and the pawn on {c5} already point at {b2}.", "Rook to {b8}, {b5}, {b4}, and then open the b-file. A knight on {d4} ties it together.", 1.1, lever = if (can(false, "b4")) "b4" else null, squares = "d4", serves = listOf(pawn("b5", "b4", "a5", "a6", "c4"), go("R", "b8", "c8", v = .8), go("N", "d4", "c6", v = .8), go("Q", "b6", "a5", "c7", v = .5))),
            idea("cls-block", false, false, "Stop {f5} in front of the king", "If {f5} never comes, the attack has no way through.", "Pawn to {e6} and a knight on {e7} cover {f5}. {f5} by {-} at the right moment freezes the whole wing. {d5} in the centre is the other answer.", 1.0, "cls-king", serves = listOf(pawn("e6", "f5", "d5", "h5", "h6"), go("N", "e7", "f6", "g6", v = .8), cover("f5", "d5"), swap("B", .6)))) }

    private fun stonewall(k: Kit): Structure? = with(k) {
        if (!(has("d4", "f4") && any("e3") && foe("d5"))) return null
        make("Stonewall", "{+}’s pawns on {d4} and {f4} nail down {e5} and give up {e4} for it. The knight on {e5} will be strong, the {dark}-squared bishop behind the wall weak. Both facts last all game.", "d4 f4 e3 d5",
            idea("sto-king", true, true, "Knight to {e5} and a direct attack on the king", "The wall makes the centre safe, so {+} can send pieces to the kingside without looking back.", "Knight to {e5}, bishop to {d3}, rook to {f3} and {h3}, queen to {h5}.", 1.2, squares = "e5", serves = listOf(go("N", "e5", "f3", "d2", v = .9), go("B", "d3"), go("R", "f3", "h3", "g3"), go("Q", "h5", "f3", "e1", "h4", v = .8), pawn("g4", "h4", "f5"))),
            idea("sto-cover", true, false, "Watch {e4}, and trade whatever lands there", "It is the only permanent hole in {+}’s camp.", "Keep a bishop on {d3} and a knight on {d2} or {c3}. If a knight settles on {e4}, exchange it at once.", .9, "sto-e4 sto-c5", serves = listOf(swap("NB"), cover("e4"), pawn("c3", v = .6))),
            idea("sto-e4", false, true, if (abs(p[s("e4")]) in N..B && (p[s("e4")] > 0) != h) "Use the strong knight on {e4}" else "Occupy {e4}", "With the f-pawn on {f4}, no {+} pawn can chase a knight from there.", "Knight to {e4}, supported by {f5} if needed. It blocks the attack and looks at {c3} and {g3}.", 1.0, squares = "e4", goal = go("N", "e4"), serves = listOf(go("N", "e4", "d7", "f6", v = .9), pawn("f5"), cover("e4"))),
            if (can(false, "c5")) idea("sto-c5", false, true, "Open the queenside with {c5}", "{+}’s pieces look at the kingside, so the other wing is thinly held.", "{c5} and then the c-file. The sooner it opens, the fewer pieces {+} can spare for the attack.", 1.1, lever = "c5", serves = listOf(pawn("c5", "b5", "b6", "c4"), lines("c"), go("Q", "b6", "c7", v = .5))) else null,
            idea("sto-trade", false, false, "Exchange the {light}-squared bishop on {d3}", "It is {+}’s best attacker, and without it the bad bishop is all that is left.", "Pawn to {b6} and bishop to {a6}, or bishop to {f5}.", 1.1, "sto-king", serves = listOf(swap("B"), go("B", "a6", "f5", "g4", "b7", v = .8), pawn("b6", "g6", v = .6)))) }

    private fun cFile(k: Kit): Structure? = with(k) {
        if (!(has("d4") && foe("d5") && none('c') && foeNone('c') && !none('e') && !foeNone('e'))) return null
        fun Kit.half(): List<Idea> = listOfNotNull(
            idea("cf-file", true, true, "Take the c-file", "It is the only open file, so whoever owns it decides where the game is played.", "Rooks to {c1} and then {c7} or the second one behind it. Trading all the rooks means giving up the winning chances.", 1.1, squares = "c1 c7", serves = listOf(lines("c", 1.0), go("RQ", "c1", "c7", "c2"), cover("c7", "c8", v = .5))),
            idea("cf-e5", true, true, "Knight to {e5} or {c5}", "{-} has given up the c-pawn, so nothing can chase a knight from {c5}. On {e5} it ties pieces to the kingside.", "Knight to {e5} supported by {f4}, or by {a4} or {b3} to {c5}.", 1.0, squares = "e5 c5", serves = listOf(go("N", "e5", "c5", "a4", "b3", "d3"), pawn("f4", "b4", v = .7))),
            idea("cf-hold", true, false, "Contest the file and cover the entry squares", "An open file is worth nothing if the rook has no square to enter on.", "Oppose rooks on {c1}. Keep {c2} and {b2} covered, and trade the knight that lands in your half.", 1.0, "cf-file cf-e5", serves = listOf(lines("c"), swap("RQN"), cover("c2", "e4", "c4"), pawn("f3", "a3", v = .5))))
        Structure("Open c-file, fixed centre", "The centre is locked pawn to pawn and the c-file is the one road into either camp. The structure is level, so small things decide: who doubles on the file first, and whose bishop is not stuck behind its own pawns.", listOf("d4", "d5").map { s(it) }, Kit(a, true).half() + Kit(a, false).half()) }

    private fun exchange(k: Kit): Structure? = with(k) {
        if (!(has("d4") && foe("d5") && none('e') && foeNone('e'))) return null
        fun Kit.half(): List<Idea> = listOfNotNull(
            idea("exc-file", true, true, "Use the e-file and the post on {e5}", "With the same pawns on both sides, better placed pieces are the whole advantage.", "Rook to {e1}, knight to {e5}, bishop to {d3}. Trading all the heavy pieces on the file leads to a draw.", 1.1, squares = "e5", serves = listOf(go("R", "e1", "e5", "e3"), go("N", "e5", "g5"), go("B", "d3", "g5", "f4", v = .7), lines("e", .7))),
            idea("exc-c4", true, true, "Create an imbalance with {c4}", "It gives the position life: open lines for the pieces in return for an isolated pawn.", "Only with the pieces developed. Afterwards the plans of the isolated queen’s pawn apply.", if (can(true, "c4")) .8 else .1, lever = "c4", serves = listOf(pawn("c4"), cover("d5", v = .4))),
            idea("exc-hold", true, false, "Contest the e-file and cover {e4}", "If one side owns the file and the post, it has an attack. If neither does, it is equal.", "Oppose rooks on {e1}. Keep {f3} in reserve to push a knight away from {e4}.", 1.0, "exc-file exc-c4", serves = listOf(go("R", "e1"), pawn("f3", "h3", "c3", v = .7), swap("NBR"), cover("e4"))))
        Structure("Symmetrical centre, open e-file", "The pawns are the same on both sides, so there is no weakness to play against yet. Activity is everything: the e-file, the squares {e4} and {e5}, and the first side to create an imbalance.".let { t(it) }, listOf("d4", "d5").map { s(it) }, Kit(a, true).half() + Kit(a, false).half()) }

    private fun queensPawn(k: Kit): Structure? = with(k) {
        if (!(has("d4") && foe("d5") && any("e3", "e2") && foeAny("e6", "e7"))) return null
        fun Kit.half(): List<Idea> = listOfNotNull(
            if (can(true, "e4")) idea("qp-e4", true, true, "Break with {e4}", "It frees the pieces behind the pawns, above all the bishop shut in by {e3}.", "Prepare it with a knight on {d2} and a rook on {e1}. Ask what happens to {d4} if everything is exchanged on {e4}.", if (any("e3")) 1.0 else .6, lever = "e4", serves = listOf(pawn("e4"), pawn("f3", v = .6), go("N", "d2", "c3", v = .5), go("R", "e1", v = .7), go("Q", "c2", "e2", v = .5), cover("e4", v = .4))) else null,
            if (can(true, "c4") || any("c4")) idea("qp-c4", true, true, if (any("c4")) "Keep up the pressure on {d5}" else "Put pressure on {d5} with {c4}", "{d5} is {-}’s anchor. Making {-} choose between holding it and giving it up decides the structure.", (if (any("c4")) "Knight to {c3}, rook to {c1}, queen to {b3} if it gains time." else "Pawn to {c4}, knight to {c3}, rook to {c1}.") + " Do not hurry to exchange: the threat is stronger than taking.", 1.0, lever = if (any("c4")) null else "c4", squares = "d5", serves = listOf(pawn("c4", "c5"), go("N", "c3"), lines("c", .8), go("Q", "b3", "c2", v = .6), cover("d5", v = .5))) else null,
            idea("qp-e5", true, true, "Settle a knight on {e5}", "The pawn on {d4} protects it, and {-} needs {f6} to remove it, which weakens {e6} and the king.", "Knight to {e5}, bishop to {d3}, then {f4} or the queen to {f3}.", 1.0, squares = "e5", goal = go("N", "e5"), serves = listOf(go("N", "e5", "f3", "d2", v = .9), pawn("f4", v = .8), go("B", "d3", "f4", "g3", v = .5), go("Q", "f3", "h5", v = .6))),
            idea("qp-hold", true, false, "Cover {e4} and keep {d4} supported", "{-}’s two active ideas are a knight on {e4} and a break with {c5} or {e5}.", "Bishop to {d3} and a knight on {d2} look after {e4}. Pawn to {c3} makes {d4} solid. Trade bishops if {-}’s is the better one.", .9, "qp-e4 qp-c4 qp-e5", serves = listOf(pawn("c3", "h3", "a3", v = .7), go("B", "d3", "e2", v = .7), swap("NB"), cover("e4", "d4", "c5"))))
        Structure("Queen’s pawn centre, d4 against d5", "The centre is fixed on {d4} and {d5}, so nobody attacks through the middle without a pawn break first. Each side has the same two: the c-pawn and the e-pawn. Who gets one in under good conditions gets the better pieces.".let { t(it) }, listOf("d4", "d5").map { s(it) }, Kit(a, true).half() + Kit(a, false).half()) }

    private fun dFile(k: Kit): Structure? = with(k) {
        if (!(has("e4") && foe("e5") && none('d') && foeNone('d'))) return null
        fun Kit.half(): List<Idea> = listOfNotNull(
            idea("df-file", true, true, "Take the d-file", "It is the one open road, and it leads to {d7}.", "Connect the rooks and be first on {d1}. Prepare a square to enter on before you trade.", 1.1, squares = "d1 d7", serves = listOf(lines("d", 1.0), cover("d7", "d8", v = .4))),
            idea("df-knight", true, true, "Bring a knight to {d5} or {f5}", "{e4} supports both squares. {-} can only chase it with a pawn move that leaves something weak.", "By {e3} or {c3} to {d5}, or by {h4} or {g3} to {f5}.", 1.0, squares = "d5 f5", serves = listOf(go("N", "d5", "f5", "e3", "c3", "c4", "h4", "g3", "d2", "f1", v = .9), go("B", "c4", v = .5))),
            idea("df-hold", true, false, "Contest the file and keep {d4} and {f4} covered", "{-} has the same plans in mirror image, so what you take away counts as much as what you do.", "Pawn to {c3} keeps knights out of {d4}. Oppose rooks on {d1}, and trade a knight that settles.", 1.0, "df-file df-knight", serves = listOf(pawn("c3", "g3", "h3", "a4", "f3", v = .7), lines("d"), swap("NBRQ"), cover("d4", "f4"))))
        Structure("Open d-file, e4 against e5", "One centre pawn each and an open d-file. Heavy pieces tend to be exchanged there, so the better minor piece and the better squares usually decide.", listOf("e4", "e5").map { s(it) }, Kit(a, true).half() + Kit(a, false).half()) }

    private fun open(k: Kit): Structure? = with(k) {
        if (!(none('d') && none('e') && foeNone('d') && foeNone('e'))) return null
        Structure("Open centre", "There are no centre pawns left. Lines are open, pieces reach everything, and every loose piece and exposed king matters at once. Time counts for more than structure here.", emptyList(), emptyList()) }
}
