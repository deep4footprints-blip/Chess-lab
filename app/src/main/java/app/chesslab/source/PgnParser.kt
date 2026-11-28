package app.chesslab.source

import app.chesslab.lichess.LichessGame
import java.security.MessageDigest
import java.util.Calendar
import java.util.TimeZone

data class PgnGame(
    val tags: Map<String, String>,
    val sanMoves: List<String>,
    /** Centiseconds remaining after each ply, or empty when not every move carries [%clk]. */
    val clocksCs: List<Int>,
)

class PgnException(message: String) : Exception(message)

/** Minimal, tolerant PGN reader: first game only; comments, NAGs and variations are skipped. */
object PgnParser {
    private val tagRe = Regex("^\\[(\\w+)\\s+\"((?:[^\"\\\\]|\\\\.)*)\"\\]\\s*$")
    private val clkRe = Regex("\\[%clk\\s+(\\d+):(\\d{1,2}):(\\d{1,2}(?:\\.\\d+)?)\\]")
    private val results = setOf("1-0", "0-1", "1/2-1/2", "½-½", "*")

    fun parse(text: String): PgnGame {
        val tags = LinkedHashMap<String, String>()
        val body = StringBuilder()
        var inMoves = false
        for (rawLine in text.replace("\r", "").lines()) {
            val line = rawLine.trim()
            if (!inMoves && line.startsWith("[")) {
                tagRe.matchEntire(line)?.let { tags[it.groupValues[1]] = it.groupValues[2].replace("\\\"", "\"") }
                continue
            }
            if (line.isEmpty()) { if (body.isNotEmpty()) inMoves = true; continue }
            if (inMoves && line.startsWith("[Event ")) break // second game
            inMoves = true
            if (line.startsWith("%")) continue
            body.append(line.substringBefore(';')).append(' ')
        }

        val moves = ArrayList<String>()
        val clocks = ArrayList<Int?>()
        val s = body.toString()
        var i = 0
        var depth = 0
        val token = StringBuilder()
        fun flush() {
            if (token.isEmpty()) return
            val t = token.toString()
            token.setLength(0)
            if (depth > 0) return
            var m = t.replace(Regex("^\\d+\\.+"), "")
            if (m.isEmpty() || m.matches(Regex("\\d+\\.*")) || m in results || m.startsWith("$")) return
            m = m.trimEnd('!', '?')
            if (m.isEmpty()) return
            moves += m
            clocks += null
        }
        while (i < s.length) {
            val c = s[i]
            when {
                c == '{' -> {
                    flush()
                    val end = s.indexOf('}', i + 1).let { if (it < 0) s.length else it }
                    val comment = s.substring(i + 1, end)
                    if (depth == 0 && clocks.isNotEmpty()) {
                        clkRe.find(comment)?.let { mm ->
                            val h = mm.groupValues[1].toInt(); val mi = mm.groupValues[2].toInt(); val se = mm.groupValues[3].toDouble()
                            clocks[clocks.size - 1] = Math.round((h * 3600 + mi * 60 + se) * 100).toInt()
                        }
                    }
                    i = end + 1
                    continue
                }
                c == '(' -> { flush(); depth++ }
                c == ')' -> { flush(); if (depth > 0) depth-- }
                c.isWhitespace() -> flush()
                else -> token.append(c)
            }
            i++
        }
        flush()
        if (moves.isEmpty()) throw PgnException("No moves found in the PGN.")
        val allClocks = clocks.all { it != null }
        return PgnGame(tags, moves, if (allClocks) clocks.map { it!! } else emptyList())
    }

    private fun speedFor(base: Int?, inc: Int?): String {
        if (base == null) return "correspondence"
        val est = base + 40 * (inc ?: 0)
        return when {
            est < 30 -> "ultraBullet"
            est < 180 -> "bullet"
            est < 480 -> "blitz"
            est < 1500 -> "rapid"
            else -> "classical"
        }
    }

    private fun epoch(date: String?, time: String?): Long {
        val d = date?.split('.')?.mapNotNull { it.toIntOrNull() }
        if (d == null || d.size < 3) return System.currentTimeMillis()
        val t = time?.split(':')?.mapNotNull { it.toIntOrNull() }.orEmpty()
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.clear()
        cal.set(d[0], d[1] - 1, d[2], t.getOrElse(0) { 0 }, t.getOrElse(1) { 0 }, t.getOrElse(2) { 0 })
        return cal.timeInMillis
    }

    /** "https://www.chess.com/openings/Sicilian-Defense-Najdorf-Variation-6.Bg5" -> "Sicilian Defense Najdorf Variation". */
    fun openingFromEcoUrl(url: String?): String? {
        val slug = url?.substringAfter("/openings/", "")?.takeIf { it.isNotEmpty() } ?: return null
        val words = slug.split('-').takeWhile { !it.first().isDigit() }
        return words.joinToString(" ").ifEmpty { null }
    }

    private fun shortHash(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).take(6).joinToString("") { "%02x".format(it) }

    /** Converts a parsed PGN into the importer's game model. */
    fun toGame(pgn: PgnGame, idPrefix: String, sourceUrl: String?, sourceId: String? = null): LichessGame {
        val t = pgn.tags
        val variantTag = t["Variant"]?.lowercase()
        val fen = t["FEN"]?.takeIf { (t["SetUp"] ?: "1") == "1" }
        val variant = when {
            variantTag != null && variantTag !in setOf("standard", "from position") -> variantTag
            fen != null -> "fromPosition"
            else -> "standard"
        }
        val tc = t["TimeControl"]?.takeIf { it != "-" && it != "?" }
        val base = tc?.substringBefore('+')?.substringBefore('/')?.toIntOrNull()?.takeIf { !tc.contains('/') }
        val inc = tc?.substringAfter('+', "")?.toIntOrNull()
        val result = t["Result"] ?: "*"
        val winner = when (result) { "1-0" -> "white"; "0-1" -> "black"; else -> null }
        val term = t["Termination"]?.lowercase().orEmpty()
        val status = when {
            "checkmate" in term -> "mate"
            "resign" in term -> "resign"
            "time" in term -> "outoftime"
            "abandon" in term -> "abandoned"
            "stalemate" in term -> "stalemate"
            "repetition" in term || "agreement" in term || "insufficient" in term || "50" in term -> "draw"
            result == "*" -> "started"
            winner == null -> "draw"
            else -> "resign"
        }
        val id = idPrefix + (sourceId ?: shortHash(pgn.sanMoves.joinToString(" ") + t["White"] + t["Black"] + t["Date"]))
        return LichessGame(
            id = id, rated = (t["Event"] ?: "").contains("Rated", ignoreCase = true), variant = variant,
            speed = speedFor(base, inc), createdAtUtc = epoch(t["UTCDate"] ?: t["Date"], t["UTCTime"] ?: t["StartTime"]),
            status = status, winner = winner,
            whiteName = t["White"]?.takeIf { it.isNotBlank() && it != "?" } ?: "White",
            blackName = t["Black"]?.takeIf { it.isNotBlank() && it != "?" } ?: "Black",
            whiteId = t["White"]?.lowercase(), blackId = t["Black"]?.lowercase(),
            whiteRating = t["WhiteElo"]?.toIntOrNull(), blackRating = t["BlackElo"]?.toIntOrNull(),
            whiteRatingDiff = t["WhiteRatingDiff"]?.toIntOrNull(), blackRatingDiff = t["BlackRatingDiff"]?.toIntOrNull(),
            whiteAccuracy = null, blackAccuracy = null,
            eco = t["ECO"]?.takeIf { it != "?" }, openingName = t["Opening"] ?: openingFromEcoUrl(t["ECOUrl"]), openingPly = null,
            moves = pgn.sanMoves, clocksCs = pgn.clocksCs, initialSec = base, incrementSec = inc,
            pgn = null, initialFen = fen, sourceUrl = sourceUrl ?: t["Link"] ?: t["Site"]?.takeIf { it.startsWith("http") },
        )
    }
}
