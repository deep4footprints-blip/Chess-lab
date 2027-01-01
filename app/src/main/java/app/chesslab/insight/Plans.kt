package app.chesslab.insight

import app.chesslab.chess.B
import app.chesslab.chess.K
import app.chesslab.chess.Move
import app.chesslab.chess.N
import app.chesslab.chess.P
import app.chesslab.chess.Position
import app.chesslab.chess.Q
import app.chesslab.chess.R
import app.chesslab.chess.sqName
import app.chesslab.review.Why
import kotlin.math.abs

/** Plans that come from the position itself rather than from a known structure. */
object Plans {
    private fun list(x: List<Int>) = and(x.map { sqName(it) })
    private fun moves(kinds: IntArray, to: List<Int>, v: Double = 1.0): Serves = { p, m -> if (abs(p[m.from]) in kinds && m.to in to) v else 0.0 }
    private val ANY = intArrayOf(N, B, R, Q)

    fun of(a: Anatomy, w: Boolean, known: Structure?): List<Idea> {
        val p = a.p; val c = a.camp(w); val o = a.camp(!w); val me = side(w); val he = side(!w); val out = ArrayList<Idea>()
        val up = Why.balance(p, w); val theirs = a.weaknesses(!w); val mine = a.weaknesses(w); val keys = known?.ideas.orEmpty().filter { it.white == w }.map { it.key }.toSet()
        fun add(key: String, attack: Boolean, name: String, why: String, how: String, weight: Double, answers: String = "", arrows: List<Move> = emptyList(), squares: List<Int> = emptyList(), lever: Int? = null, goal: Serves? = null, serves: List<Serves>) {
            out += Idea(key, w, attack, name, why, how, weight, answers.split(' ').filter { it.isNotEmpty() }.toSet(), arrows, squares, lever, goal ?: lever?.let { l -> { q: Position, m: Move -> if (abs(q[m.from]) == P && m.to == l) 1.0 else 0.0 } }, best(serves))
        }

        // ---- attack

        theirs.firstOrNull { it.flaw in listOf(Flaw.ISOLATED, Flaw.BACKWARD, Flaw.DOUBLED, Flaw.LOOSE) && it.weight >= .7 }?.let { t ->
            val front = sq(file(t.sq), rank(t.sq, w) - 1, w); val open = o.exposed(t.sq)
            add("target", true, "Play against the pawn on ${sqName(t.sq)}", "It is ${when (t.flaw) { Flaw.ISOLATED -> "isolated"; Flaw.BACKWARD -> "backward"; Flaw.DOUBLED -> "doubled"; else -> "short of protection" }}, so $he has to guard it with pieces. Pieces that guard are not attacking.",
                (if (open && p[front] == 0 && t.flaw != Flaw.DOUBLED) "First fix it: control ${sqName(front)} so it cannot advance. Then " else "") + (if (open && (c.rooks + c.queens).isNotEmpty()) "${if (c.rooks.size > 1) "double rooks" else "put heavy pieces"} on the ${fileName(file(t.sq))}" else "aim a piece at it from the side or along a diagonal") + ", and add attackers until $he runs out of defenders. Often the win comes elsewhere, because those defenders are tied down.",
                .55 + .4 * t.weight, squares = listOf(t.sq), serves = listOf({ q, m -> if (abs(q[m.from]) != P) covers(q, m, listOf(t.sq), 1.0) else 0.0 }, { q, m -> if (open && abs(q[m.from]) in R..Q && file(m.to) == file(t.sq)) .9 else 0.0 }, { q, m -> if (abs(q[m.from]) != P) covers(q, m, listOf(front), .5) else 0.0 }))
        }
        a.posts(w).firstOrNull { it.route.size in 1..3 && abs(p[it.from]) == N && it.weight >= .95 && c.knights.none { k -> a.posts(w).any { q -> q.from == k && q.to == k } } }?.let { t ->
            add("outpost", true, "Bring the knight from ${sqName(t.from)} to ${sqName(t.to)}", "No $he pawn can ever chase it from there" + (if (c.pawnGuards(t.to) > 0) ", and a pawn protects it. A knight like that can outweigh a rook." else ". It needs a piece to protect it there, so bring one along."),
                "The route is ${(listOf(t.from) + t.route).joinToString("–") { sqName(it) }}. Before you start, see which $he piece could be exchanged for it on arrival, and remove that piece first if you can.", .5 + .45 * t.weight, arrows = arrows(t.from, t.route), squares = listOf(t.to), goal = moves(intArrayOf(N), listOf(t.to)),
                serves = listOf(moves(intArrayOf(N), t.route), { q, m -> if (abs(q[m.to]) in N..B && m.to !in c.pawns && q.hits(m.to).contains(t.to)) .7 else 0.0 }))
        }
        val dang = a.danger(!w); val eyes = a.attackers(!w).size
        if (!a.endgame && dang >= .6 && o.kingWing != 0 || dang >= 1.0) {
            val f = file(o.king); val near = (f - 1..f + 1).filter { it in 0..7 }; val bare = near.filter { o.on(it).isEmpty() }
            val guards = o.minors.count { s -> p.hits(s).any { gap(it, o.king) <= 1 } }; val spare = c.pieces.size - c.asleep.size
            add("king", true, if (o.kingWing == 0) "Open the centre while the king is still there" else "Attack the king", "$he’s king has ${if (bare.isNotEmpty()) "no pawn on the ${and(bare.map { "${'a' + it}" })}-file" + (if (bare.size > 1) "s" else "") else "little cover"}. $me has ${Anatomy.NUMBER[eyes]} piece${if (eyes == 1) "" else "s"} looking at it against ${Anatomy.NUMBER[guards]} minor-piece defender${if (guards == 1) "" else "s"}.",
                (if (eyes < 3) "An attack needs at least one more attacker than there are defenders, so bring the next piece first" + (if (spare > eyes) ", the one doing least" else "") + ". " else "There are enough pieces there, so look for a way to open a line before $he regroups. ") + "Trade the piece that defends best, not the ones that attack.",
                .45 + .45 * dang + .1 * eyes, squares = listOf(o.king), serves = listOf({ q, m -> val k = (0..63).first { q[it] == if (w) -K else K }; if (abs(q[m.from]) in N..Q && q.play(m).hits(m.to).any { gap(it, k) <= 1 } && q.hits(m.from).none { gap(it, k) <= 1 }) 1.0 else if (gap(m.to, k) <= 2 && abs(q[m.from]) != K) .8 else 0.0 }, { q, m -> if (abs(q[m.from]) == P && file(m.to) in near && rank(m.to, w) >= 3) .7 else 0.0 }))
        }
        if (a.oppositeCastling) {
            val f = file(o.king); val near = (f - 1..f + 1).filter { it in 0..7 }
            add("storm", true, "Race with the pawns in front of the enemy king", "The kings are on opposite sides, so $me can throw pawns forward without weakening its own king. Speed decides, not material.", "Push the pawn that makes contact soonest. Every move that opens a line counts, and a pawn sacrificed to open one is usually worth it. Do not stop to win pawns on the other side.", 1.15, serves = listOf({ q, m -> if (abs(q[m.from]) == P && file(m.to) in near) 1.0 else if (abs(q[m.from]) in R..Q && file(m.to) in near) .7 else 0.0 }))
        }
        // files nobody owns
        if (c.rooks.isNotEmpty()) a.openFiles.map { f -> f to (c.rooks.count { file(it) == f } + c.queens.count { file(it) == f } - o.rooks.count { file(it) == f } - o.queens.count { file(it) == f }) }.filter { it.second <= 1 }.maxByOrNull { (f, v) -> -abs(f - 3.5) - if (v > 0) 1 else 0 }?.let { (f, v) ->
            val inn = (6 downTo 5).map { sq(f, it, w) }.firstOrNull { o.pawnGuards(it) == 0 }
            add("file", true, if (v > 0) "Double on the open ${fileName(f)}" else "Take the open ${fileName(f)}", if (v > 0) "$me is there first. A second heavy piece behind it makes the file ${me}’s for good." else "A file with no pawns is the only road a rook has into the enemy camp.", "Rooks to the file" + (if (inn != null) ", then into ${sqName(inn)}, which no $he pawn covers" else ", but first find a square where a rook can enter, because without one the file is worth little") + ". Do not trade rooks unless the next one can take over.", .75, squares = listOfNotNull(inn), serves = listOf({ q, m -> if (abs(q[m.from]) in R..Q && file(m.to) == f) 1.0 else 0.0 }, { q, m -> if (inn != null && m.to == inn && abs(q[m.from]) in R..Q) 1.0 else 0.0 }))
        }
        c.pawns.filter { c.passed(it) }.maxByOrNull { rank(it, w) }?.let { s ->
            val r = rank(s, w); val stop = sq(file(s), r + 1, w); val blocked = p[stop] != 0 && (p[stop] > 0) != w
            add("passer", true, "Push the passed pawn on ${sqName(s)}", "No pawn can stop it, so $he must use a piece. That piece is then missing everywhere else.", (if (blocked) "Drive the blocking ${PIECE[abs(p[stop])]} off ${sqName(stop)} first. " else "Control ${sqName(stop)} first, then push. ") + "A rook belongs behind it. With most pieces gone, every step is a threat by itself.",
                .45 + .12 * r + (if (a.endgame) .35 else 0.0) + if (c.pawnGuards(s) > 0) .1 else 0.0, squares = listOf(s), serves = listOf({ q, m -> if (abs(q[m.from]) == P && file(m.from) == file(s) && m.from >= 0) 1.0 else 0.0 }, { q, m -> if (abs(q[m.from]) == R && file(m.to) == file(s) && rank(m.to, w) < r) .9 else 0.0 }, { q, m -> covers(q, m, listOf(stop), .5) }))
        }
        if (o.kingWing == 0 && !o.castled && !a.endgame && a.queensOn && p.fullmove > 7 && a.centre != Centre.CLOSED && dang < 1.0) a.levers(w).firstOrNull { file(it.hits) in 3..4 }?.let { l ->
            add("centre", true, "Open the centre before the king gets away", "$he has not castled. An open e- or d-file turns that into a problem at once.", "${sqName(l.to)} is the break. Development matters more than a pawn here: give one up if it keeps the king in the middle.", 1.0, lever = l.to, squares = listOf(o.king), serves = listOf({ q, m -> if (m.to == l.to && abs(q[m.from]) == P) 1.0 else 0.0 }, { q, m -> if (abs(q[m.from]) in R..Q && file(m.to) in 3..4) .7 else 0.0 }))
        }
        if (known == null || known.ideas.none { it.white == w && it.lever != null }) a.levers(w).firstOrNull { it.backed >= it.guarded - 1 }?.let { l ->
            add("break", true, "Prepare the pawn break ${sqName(l.to)}", "It challenges the pawn on ${sqName(l.hits)}. Without a pawn break, pieces end up shuffling in front of each other.", if (l.backed > l.guarded) "${sqName(l.to)} is controlled ${l.backed} to ${l.guarded}, so it can be played when the pieces behind it are ready to use the open line." else "$he controls ${sqName(l.to)} at least as well for now (${l.guarded} against ${l.backed}), so add support first.", .7, lever = l.to, squares = listOf(l.hits), serves = listOf({ q, m -> if (abs(q[m.from]) == P && (m.to == l.to || m.from == l.from)) 1.0 else 0.0 }, { q, m -> covers(q, m, listOf(l.to), .5) }))
        }
        if (a.bishopPair == w && !a.endgame) add("pair", true, "Open the position for the two bishops", "Two bishops cover both colours and get stronger with every pawn that leaves the board.", "Exchange pawns, not bishops. Take away the squares where $he’s knights could settle.", .6, serves = listOf({ q, m -> if (abs(q[m.from]) == P && abs(q[m.to]) == P) .9 else 0.0 }, { q, m -> if (abs(q[m.from]) == B && q[m.to] == 0) .5 else 0.0 }))
        if (up >= 2) add("convert", true, "Trade pieces and keep it simple", "$me is ahead in material. Each trade makes the extra material a larger share of what is left.", "Exchange pieces, not pawns. Before every move, ask what $he wants, because the only way to lose this is to allow activity.", 1.1 + .05 * up.coerceAtMost(8), serves = listOf(swaps("NBRQ"), { q, m -> if (a.endgame && abs(q[m.from]) == K) .5 else 0.0 }))
        if (a.endgame) {
            val t = theirs.firstOrNull { it.flaw != Flaw.KING && it.flaw != Flaw.HOLE }
            add("march", true, "Bring the king into the game", "With the queens gone the king is a fighting piece, worth about as much as a minor piece.", "Head for " + (if (t != null) "the pawn on ${sqName(t.sq)}, where $he is weakest" else "the centre first, and choose a wing from there") + ".", .9, squares = listOfNotNull(t?.sq), serves = listOf({ q, m -> if (abs(q[m.from]) == K && (rank(m.to, w) > rank(m.from, w) || abs(file(m.to) - 3.5) < abs(file(m.from) - 3.5))) 1.0 else 0.0 }))
            if (c.rooks.isNotEmpty()) add("active", true, "Use the rook actively", "In rook endings an active rook is usually worth more than a pawn. A rook that only defends gives the other king a free hand.", "Attack pawns from behind or from the side, and keep the rook far enough away that the enemy king cannot chase it.", .9, serves = listOf({ q, m -> if (abs(q[m.from]) == R && (rank(m.to, w) >= 4 || q.play(m).hits(m.to).any { q[it] == if (w) -P else P })) 1.0 else 0.0 }))
            if (up <= 0) add("simplify", false, "Trade pawns and stay active", "The fewer pawns are left, the harder it is for the other side to win.", "Exchange pawns whenever the trade is even. Keep the king in front of the enemy’s most dangerous pawn and the ${if (c.rooks.isNotEmpty()) "rook" else "remaining piece"} free to give checks or attack from behind.", .85, "march passer majority active break convert", serves = listOf({ q, m -> if (abs(q[m.from]) == P && abs(q[m.to]) == P) 1.0 else if (abs(q[m.from]) == K) .7 else if (abs(q[m.from]) in N..Q && rank(m.to, w) >= 4) .7 else 0.0 }))
            val wing = listOf(0..3, 4..7).firstOrNull { r -> c.pawns.count { file(it) in r } > o.pawns.count { file(it) in r } && c.pawns.none { file(it) in r && c.passed(it) } }
            if (wing != null) add("majority", true, "Make a passed pawn on the ${if (wing.first == 0) "queenside" else "kingside"}", "$me has ${c.pawns.count { file(it) in wing }} pawns there against ${o.pawns.count { file(it) in wing }}.", "Lead with the pawn that has no $he pawn in front of it, and support it with its neighbours.", .8, serves = listOf({ q, m -> if (abs(q[m.from]) == P && file(m.to) in wing) 1.0 else 0.0 }))
        }

        // ---- defence

        if (a.opening && c.asleep.isNotEmpty() || !c.castled && c.canCastle && !a.endgame) {
            val n = c.asleep
            add("develop", false, if (c.canCastle && !c.castled) "Castle and finish development" else "Finish development", (if (c.canCastle && !c.castled) "The king is still in the middle" + (if (n.isNotEmpty()) " and the ${and(n.map { PIECE[abs(p[it])] + " on " + sqName(it) })} ha${if (n.size == 1) "s" else "ve"} not moved. " else ". ") else "The ${and(n.map { PIECE[abs(p[it])] + " on " + sqName(it) })} ha${if (n.size == 1) "s" else "ve"} not moved. ") + "No plan works a piece short.", "Bring out the piece whose square is already clear. The one that is not, keep for last.", if (c.canCastle && !c.castled) 1.15 else .9, "king centre storm", squares = n, serves = listOf({ q, m -> if (abs(q[m.from]) == K && abs(m.to - m.from) == 2) 1.0 else if (abs(q[m.from]) in N..B && rank(m.from, w) == 0) .9 else 0.0 }))
        }
        val risk = a.danger(w)
        if (risk >= .75 && !a.endgame) {
            val k = c.king; val bad = a.attackers(w)
            add("shelter", false, "Take the sting out of the attack on the king", (if (bad.isEmpty()) "Nothing is aimed at it yet, but its cover is thin." else "$he’s ${and(bad.take(3).map { PIECE[abs(p[it])] + " on " + sqName(it) })} ${if (bad.size == 1) "is" else "are"} aimed at it."), "Trade the most dangerous attacker, above all the queen. Defend with as few pieces as will do, and only move a pawn in front of the king if there is no other way, because it cannot go back.", .5 + .55 * risk, "king storm centre sch-king iqp-attack fr-king sto-king cls-king kid-f5 dra-h carl-king", squares = bad.take(3), serves = listOf({ q, m -> if (abs(q[m.from]) == K) .7 else if (abs(q[m.from]) in N..Q && q.play(m).hits(m.to).any { gap(it, k) <= 1 } && q.hits(m.from).none { gap(it, k) <= 1 }) .8 else 0.0 }, swaps("NBRQ"), { q, m -> if (m.to in bad) 1.0 else 0.0 }))
            if (a.centre != Centre.CLOSED && o.kingWing * c.kingWing != 0) a.levers(w).firstOrNull { file(it.to) in 2..5 && file(it.hits) in 3..4 }?.let { l -> add("counter", false, "Hit back in the centre with ${sqName(l.to)}", "An attack on the side needs a quiet centre. If the middle opens, the attackers are on the wrong side of the board.", "Prepare ${sqName(l.to)} and keep it ready. The best moment is right after $he has spent a move on the wing.", .95, "king storm sch-king cls-king fr-king sto-king", lever = l.to, serves = listOf({ q, m -> if (m.to == l.to && abs(q[m.from]) == P) 1.0 else 0.0 }, { q, m -> covers(q, m, listOf(l.to), .5) })) }
        }
        mine.firstOrNull { it.flaw in listOf(Flaw.ISOLATED, Flaw.BACKWARD, Flaw.LOOSE, Flaw.DOUBLED) && it.weight >= .75 }?.let { t ->
            val stop = sq(file(t.sq), rank(t.sq, w) + 1, w)
            add("guard", false, "Look after the pawn on ${sqName(t.sq)}, or get rid of it", "It is ${me}’s main weakness, and passive defence of it loses slowly.", "Best is to push or exchange it. Next best is to protect it with the piece that has least else to do. If neither works, give it up for activity rather than tie everything to it.", .5 + .35 * t.weight, "target iqp-press", squares = listOf(t.sq), serves = listOf({ q, m -> if (m.from == t.sq) 1.0 else 0.0 }, { q, m -> covers(q, m, listOf(t.sq), .8) }, { q, m -> covers(q, m, listOf(stop), .4) }))
        }
        o.pawns.filter { o.passed(it) }.maxByOrNull { rank(it, !w) }?.let { s ->
            val stop = sq(file(s), rank(s, !w) + 1, !w); val r = rank(s, !w); if (r < 3 && !a.endgame) return@let
            add("block", false, "Blockade the passed pawn on ${sqName(s)}", "Stopped, it is just a pawn that needs protection. Moving, it decides games.", "Put a piece on ${sqName(stop)}. A knight is the best blocker, because it loses nothing by standing there. A queen is the worst.", .5 + .13 * r, "passer", squares = listOf(stop), serves = listOf({ q, m -> if (m.to == stop && abs(q[m.from]) != P) 1.0 else 0.0 }, { q, m -> covers(q, m, listOf(stop, s), .7) }))
        }
        o.minors.filter { s -> rank(s, !w) in 3..5 && !c.canGuard(s) && (o.pawnGuards(s) > 0) && abs(p[s]) == N }.maxByOrNull { rank(it, !w) }?.let { s ->
            add("evict", false, "Exchange the knight on ${sqName(s)}", "No pawn can chase it, so only a trade removes it.", "Offer the piece that does least for you. Even a bishop is a fair price for a knight like that.", .95, "outpost bol-d5 mar-squeeze sto-e4 carl-king qp-e5", squares = listOf(s), serves = listOf({ q, m -> if (m.to == s) 1.0 else 0.0 }, { q, m -> if (abs(q[m.from]) in N..B) covers(q, m, listOf(s), .8) else 0.0 }))
        }
        if (a.openFiles.isNotEmpty() && c.rooks.isNotEmpty()) a.openFiles.firstOrNull { f -> o.rooks.any { file(it) == f } && c.rooks.none { file(it) == f } }?.let { f ->
            add("oppose", false, "Contest the ${fileName(f)}", "$he’s rook has it alone. Left like that, it gets in.", "Oppose it with a rook, or cover every square it could enter on.", .8, "file", serves = listOf({ q, m -> if (abs(q[m.from]) in R..Q && file(m.to) == f) 1.0 else 0.0 }))
        }
        if (up <= -2) add("resist", false, "Keep the pieces on and make threats", "$me is behind in material, so a quiet game is a lost one.", "Avoid trading pieces. Trade pawns instead: fewer pawns mean more drawn endings. Look for the move that gives $he the hardest decision.", 1.1, "convert", serves = listOf({ q, m -> if (abs(q[m.from]) != P && q[m.to] == 0 && q.play(m).inCheck) .8 else if (abs(q[m.from]) == P && abs(q[m.to]) == P) .8 else if (abs(q[m.from]) in N..Q && q[m.to] == 0 && rank(m.to, w) > rank(m.from, w)) .5 else 0.0 }))
        return out.filter { it.key !in keys }
    }

    /** What the other side most wants to play, turned into something to prevent. */
    fun prevent(a: Anatomy, w: Boolean, lever: Int, threat: Idea): Idea = Idea("stop", w, false, "Make ${sqName(lever)} difficult", "It is the move ${side(!w)}’s whole plan runs through. Stopping one pawn move can be worth more than making three of your own.", "Keep ${sqName(lever)} covered once more than ${side(!w)} does, and check it again before each quiet move.", .55, setOf(threat.key), squares = listOf(lever)) { p, m -> covers(p, m, listOf(lever), .8) }
}
