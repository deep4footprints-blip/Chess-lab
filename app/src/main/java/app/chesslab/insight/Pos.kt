package app.chesslab.insight

import app.chesslab.domain.Color

/**
 * Lightweight board for explaining positions (attack maps, material, structure). It is not a
 * rules engine: legality comes from the engine's own lines and from ChessSupport. Square index
 * 0 = a8 … 63 = h1, matching ChessSupport.placement.
 */
class Pos private constructor(
    val cells: CharArray,
    val stm: Color,
    private val castling: String,
    private val ep: Int?,
) {
    fun at(i: Int): Char = cells[i]

    /** FEN good enough for drawing (placement and side to move; castling/en passant as known). */
    fun fen(): String {
        val sb = StringBuilder()
        for (r in 0 until 8) {
            var empty = 0
            for (f in 0 until 8) {
                val c = cells[r * 8 + f]
                if (c == ' ') empty++ else { if (empty > 0) { sb.append(empty); empty = 0 }; sb.append(c) }
            }
            if (empty > 0) sb.append(empty)
            if (r < 7) sb.append('/')
        }
        sb.append(if (stm == Color.WHITE) " w " else " b ").append(castling.ifEmpty { "-" })
        sb.append(' ').append(ep?.let { name(it) } ?: "-").append(" 0 1")
        return sb.toString()
    }
    fun isEmpty(i: Int) = cells[i] == ' '

    fun colorAt(i: Int): Color? = cells[i].let { if (it == ' ') null else if (it.isUpperCase()) Color.WHITE else Color.BLACK }

    fun piecesOf(c: Color): List<Int> = (0 until 64).filter { colorAt(it) == c }

    fun kingSq(c: Color): Int = cells.indexOf(if (c == Color.WHITE) 'K' else 'k')

    fun material(c: Color): Int = piecesOf(c).sumOf { value(cells[it]) }

    fun count(c: Color, type: Char): Int = piecesOf(c).count { cells[it].lowercaseChar() == type }

    /** Squares attacked (not necessarily legally reachable) by the piece on [from]. */
    fun attacks(from: Int): List<Int> {
        val p = cells[from]
        if (p == ' ') return emptyList()
        val f = file(from)
        val r = rank(from)
        val out = ArrayList<Int>(8)
        fun add(df: Int, dr: Int) { val nf = f + df; val nr = r + dr; if (nf in 0..7 && nr in 1..8) out += sq(nf, nr) }
        fun ray(df: Int, dr: Int) {
            var nf = f + df; var nr = r + dr
            while (nf in 0..7 && nr in 1..8) {
                val s = sq(nf, nr); out += s
                if (cells[s] != ' ') break
                nf += df; nr += dr
            }
        }
        when (p.lowercaseChar()) {
            'p' -> { val d = if (p.isUpperCase()) 1 else -1; add(-1, d); add(1, d) }
            'n' -> for ((a, b) in KNIGHT) add(a, b)
            'k' -> for (a in -1..1) for (b in -1..1) if (a != 0 || b != 0) add(a, b)
            'b' -> { ray(1, 1); ray(1, -1); ray(-1, 1); ray(-1, -1) }
            'r' -> { ray(1, 0); ray(-1, 0); ray(0, 1); ray(0, -1) }
            'q' -> { ray(1, 1); ray(1, -1); ray(-1, 1); ray(-1, -1); ray(1, 0); ray(-1, 0); ray(0, 1); ray(0, -1) }
        }
        return out
    }

    fun attackers(target: Int, by: Color): List<Int> = piecesOf(by).filter { target in attacks(it) }

    fun inCheck(c: Color): Boolean { val k = kingSq(c); return k >= 0 && attackers(k, c.opposite()).isNotEmpty() }

    /** Destination squares of non-pawn, non-king pieces that are empty or hold an enemy piece. */
    fun mobility(c: Color): Int = piecesOf(c).filter { cells[it].lowercaseChar() in "nbrq" }
        .sumOf { from -> attacks(from).count { colorAt(it) != c } }

    /**
     * Plays a UCI move without checking legality (handles castling, en passant, promotion).
     * Returns null when the move does not fit the board (no piece of the side to move on its origin).
     */
    fun play(uci: String): Pos? {
        if (uci.length < 4) return null
        val from = runCatching { index(uci.substring(0, 2)) }.getOrNull() ?: return null
        val to = runCatching { index(uci.substring(2, 4)) }.getOrNull() ?: return null
        val p = cells[from]
        if (p == ' ' || colorAt(from) != stm) return null
        val c = cells.copyOf()
        var newEp: Int? = null
        val lower = p.lowercaseChar()
        if (lower == 'p' && to == ep && cells[to] == ' ' && file(from) != file(to)) {
            c[sq(file(to), rank(from))] = ' '
        }
        if (lower == 'p' && kotlin.math.abs(rank(to) - rank(from)) == 2) newEp = sq(file(from), (rank(from) + rank(to)) / 2)
        if (lower == 'k' && kotlin.math.abs(file(to) - file(from)) == 2) {
            val r = rank(from)
            if (file(to) == 6) { c[sq(5, r)] = c[sq(7, r)]; c[sq(7, r)] = ' ' } else { c[sq(3, r)] = c[sq(0, r)]; c[sq(0, r)] = ' ' }
        }
        c[to] = if (uci.length >= 5 && lower == 'p') {
            val pc = uci[4]
            if (p.isUpperCase()) pc.uppercaseChar() else pc.lowercaseChar()
        } else p
        c[from] = ' '
        var cast = castling
        if (lower == 'k') cast = cast.filterNot { if (p.isUpperCase()) it.isUpperCase() else it.isLowerCase() }
        for ((s, ch) in listOf(63 to 'K', 56 to 'Q', 7 to 'k', 0 to 'q')) if (from == s || to == s) cast = cast.replace(ch.toString(), "")
        return Pos(c, stm.opposite(), cast, newEp)
    }

    fun hasCastled(col: Color): Boolean {
        val k = kingSq(col)
        val home = if (col == Color.WHITE) 1 else 8
        return k >= 0 && rank(k) == home && (file(k) == 6 || file(k) == 2) &&
            !castling.any { if (col == Color.WHITE) it.isUpperCase() else it.isLowerCase() }
    }

    fun canStillCastle(col: Color): Boolean = castling.any { if (col == Color.WHITE) it.isUpperCase() else it.isLowerCase() }

    companion object {
        private val KNIGHT = listOf(1 to 2, 2 to 1, -1 to 2, -2 to 1, 1 to -2, 2 to -1, -1 to -2, -2 to -1)

        fun file(i: Int) = i % 8
        /** 1..8 */
        fun rank(i: Int) = 8 - i / 8
        fun sq(file: Int, rank: Int) = (8 - rank) * 8 + file
        fun index(name: String): Int {
            val f = name[0] - 'a'; val r = name[1] - '0'
            require(f in 0..7 && r in 1..8) { "bad square $name" }
            return sq(f, r)
        }
        fun name(i: Int): String = "${'a' + file(i)}${rank(i)}"

        fun value(p: Char): Int = when (p.lowercaseChar()) { 'p' -> 1; 'n' -> 3; 'b' -> 3; 'r' -> 5; 'q' -> 9; else -> 0 }

        fun pieceName(p: Char): String = when (p.lowercaseChar()) {
            'p' -> "pawn"; 'n' -> "knight"; 'b' -> "bishop"; 'r' -> "rook"; 'q' -> "queen"; 'k' -> "king"; else -> "piece"
        }

        fun fromFen(fen: String): Pos {
            val parts = fen.trim().split(Regex("\\s+"))
            val cells = CharArray(64) { ' ' }
            var idx = 0
            for (ch in parts[0]) {
                when {
                    ch == '/' -> {}
                    ch.isDigit() -> idx += ch.digitToInt()
                    else -> { if (idx < 64) cells[idx] = ch; idx++ }
                }
            }
            val stm = if (parts.getOrNull(1) == "b") Color.BLACK else Color.WHITE
            val castling = parts.getOrNull(2)?.takeIf { it != "-" }.orEmpty()
            val ep = parts.getOrNull(3)?.takeIf { it != "-" }?.let { runCatching { index(it) }.getOrNull() }
            return Pos(cells, stm, castling, ep)
        }
    }
}
