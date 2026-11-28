package app.chesslab.lichess

import org.json.JSONArray
import org.json.JSONObject

/** Parses one NDJSON line of the Lichess game export (spec §4.3). Returns null for blank lines. */
object LichessParser {

    private fun JSONObject.str(k: String): String? = if (has(k) && !isNull(k)) optString(k) else null
    private fun JSONObject.int(k: String): Int? = if (has(k) && !isNull(k)) optInt(k) else null
    private fun JSONObject.obj(k: String): JSONObject? = if (has(k) && !isNull(k)) optJSONObject(k) else null

    private class Side(val name: String, val id: String?, val rating: Int?, val diff: Int?, val accuracy: Int?)

    private fun side(players: JSONObject?, key: String): Side {
        val p = players?.obj(key)
        val user = p?.obj("user")
        val ai = p?.int("aiLevel")
        val name = user?.str("name") ?: if (ai != null) "Stockfish level $ai" else "Anonymous"
        return Side(name, user?.str("id") ?: user?.str("name")?.lowercase(), p?.int("rating"), p?.int("ratingDiff"), p?.obj("analysis")?.int("accuracy"))
    }

    /** @throws org.json.JSONException on malformed JSON or missing mandatory fields. */
    fun parse(line: String): LichessGame? {
        val text = line.trim()
        if (text.isEmpty()) return null
        val o = JSONObject(text)
        val players = o.obj("players")
        val w = side(players, "white")
        val b = side(players, "black")
        val movesStr = o.str("moves").orEmpty().trim()
        val clocks = ArrayList<Int>()
        o.optJSONArray("clocks")?.let { a: JSONArray -> for (i in 0 until a.length()) clocks += a.getInt(i) }
        val clock = o.obj("clock")
        val opening = o.obj("opening")
        return LichessGame(
            id = o.getString("id"),
            rated = o.optBoolean("rated", false),
            variant = o.str("variant") ?: "standard",
            speed = o.str("speed") ?: "unknown",
            createdAtUtc = o.getLong("createdAt"),
            status = o.str("status") ?: "unknownFinish",
            winner = o.str("winner"),
            whiteName = w.name, blackName = b.name, whiteId = w.id, blackId = b.id,
            whiteRating = w.rating, blackRating = b.rating,
            whiteRatingDiff = w.diff, blackRatingDiff = b.diff,
            whiteAccuracy = w.accuracy, blackAccuracy = b.accuracy,
            eco = opening?.str("eco"), openingName = opening?.str("name"), openingPly = opening?.int("ply"),
            moves = if (movesStr.isEmpty()) emptyList() else movesStr.split(Regex("\\s+")),
            clocksCs = clocks,
            initialSec = clock?.int("initial"),
            incrementSec = clock?.int("increment"),
            pgn = o.str("pgn"),
            initialFen = o.str("initialFen"),
        )
    }
}
