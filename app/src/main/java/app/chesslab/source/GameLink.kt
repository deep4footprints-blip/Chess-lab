package app.chesslab.source

/** What the user pasted into "Analyse a game". */
sealed interface GameLink {
    /** [color] is the side named in the URL (/white, /black), [ply] the #anchor if present. */
    data class Lichess(val id: String, val color: String?, val ply: Int?) : GameLink
    data class ChessCom(val id: String, val daily: Boolean) : GameLink
    data class Pgn(val text: String) : GameLink
}

object GameLinks {
    private val lichessReserved = setOf(
        "study", "broadcast", "tv", "training", "analysis", "editor", "practice", "tournament", "swiss",
        "team", "forum", "blog", "streamer", "games", "paste", "import", "inbox", "account", "learn", "puzzle",
    )
    private val lichessId = Regex("^[A-Za-z0-9]{8}([A-Za-z0-9]{4})?$")
    private val chessComPath = Regex("chess\\.com/(?:[a-z]{2}/)?(?:analysis/)?(?:game/(live|daily)|(live|daily)/game|(live|daily))/(?:game/)?(\\d+)", RegexOption.IGNORE_CASE)

    fun parse(raw: String): GameLink? {
        val input = raw.trim()
        if (input.isEmpty()) return null
        if (looksLikePgn(input)) return GameLink.Pgn(input)

        chessComPath.find(input)?.let { m ->
            val kind = (m.groupValues[1].ifEmpty { m.groupValues[2] }.ifEmpty { m.groupValues[3] }).lowercase()
            return GameLink.ChessCom(m.groupValues[4], daily = kind == "daily")
        }

        val lower = input.lowercase()
        if (lower.contains("lichess.org")) {
            // Shared text can wrap the link in other words: use the token that holds the link.
            val token = input.split(Regex("\\s+")).first { it.lowercase().contains("lichess.org") }
            val afterHost = token.substringAfter("lichess.org").trimStart('/')
            val anchor = afterHost.substringAfter('#', "").toIntOrNull()
            val path = afterHost.substringBefore('#').substringBefore('?').trimEnd('/')
            val parts = path.split('/').filter { it.isNotEmpty() }
            val first = parts.firstOrNull() ?: return null
            if (first.lowercase() in lichessReserved || first.startsWith("@")) return null
            if (!lichessId.matches(first)) return null
            val color = parts.getOrNull(1)?.lowercase()?.takeIf { it == "white" || it == "black" }
            return GameLink.Lichess(first.take(8), color, anchor)
        }
        // A bare Lichess game id.
        if (lichessId.matches(input)) return GameLink.Lichess(input.take(8), null, null)
        return null
    }

    private fun looksLikePgn(s: String): Boolean =
        s.startsWith("[") || Regex("(^|\\s)1\\.\\s*[a-hNBRQKO0]").containsMatchIn(s)
}
