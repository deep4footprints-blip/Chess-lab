package app.chesslab.lichess

import app.chesslab.chess.Move
import app.chesslab.chess.Position
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Player(val name: String, val rating: Int?)

data class Game(
    val id: String, val white: Player, val black: Player, val result: String, val how: String, val speed: String,
    val opening: String?, val playedAt: Long, val moves: List<Move>, val sans: List<String>,
    /** positions[i] is the position after i moves. */
    val positions: List<Position>,
    /** Hundredths of a second left after each move, when Lichess recorded them. */
    val clocks: List<Int>, val raw: String,
    /** Seconds added per move. */
    val increment: Int = 0, val minutes: Int? = null,
)

class LichessError(message: String) : IOException(message)

object Lichess {
    private val LINK = Regex("""lichess\.org/(?:game/export/|embed/(?:game/)?)?([A-Za-z0-9]{8})(?:[A-Za-z0-9]{4})?(?:/(white|black))?(?=[/?#\s]|$)""")
    private val NOT_GAMES = setOf("training", "analysis", "practice", "streamer", "features", "insights", "settings")

    /** Finds a game link inside pasted or shared text. Returns the id and the side the link was viewed from. */
    fun findGame(text: String): Pair<String, String?>? =
        LINK.findAll(text).firstOrNull { it.groupValues[1].lowercase() !in NOT_GAMES }?.let { it.groupValues[1] to it.groupValues[2].ifEmpty { null } }

    fun parse(json: String): Game {
        val o = JSONObject(json)
        val variant = o.optString("variant", "standard")
        if (variant != "standard" && variant != "fromPosition") throw LichessError("This is a $variant game. Chess Lab reads standard chess only.")
        fun player(c: String): Player {
            val p = o.getJSONObject("players").getJSONObject(c)
            return Player(p.optJSONObject("user")?.optString("name") ?: if (p.has("aiLevel")) "Stockfish level ${p.getInt("aiLevel")}" else p.optString("name", "Anonymous"),
                if (p.has("rating")) p.getInt("rating") else null)
        }
        var pos = Position.fromFen(o.optString("initialFen").ifEmpty { Position.START })
        val ps = arrayListOf(pos); val ms = ArrayList<Move>(); val ss = ArrayList<String>()
        for (s in o.optString("moves").split(' ').filter { it.isNotBlank() }) {
            val m = pos.parseSan(s) ?: throw LichessError("Could not read move ${ms.size / 2 + 1} ($s).")
            ms += m; ss += pos.san(m); pos = pos.play(m); ps += pos
        }
        if (ms.isEmpty()) throw LichessError("This game has no moves yet.")
        val w = o.optString("winner"); val status = o.optString("status")
        return Game(
            o.getString("id"), player("white"), player("black"),
            when { w == "white" -> "1–0"; w == "black" -> "0–1"; status in setOf("created", "started") -> "in play"; else -> "½–½" },
            when (status) { "mate" -> "checkmate"; "resign" -> "resignation"; "outoftime" -> "on time"; "timeout" -> "opponent left"; "draw" -> "draw"; "stalemate" -> "stalemate"; else -> status },
            o.optString("speed"), o.optJSONObject("opening")?.optString("name"), o.optLong("createdAt"), ms, ss, ps,
            o.optJSONArray("clocks")?.let { a -> List(a.length()) { a.getInt(it) } }.orEmpty(), json,
            o.optJSONObject("clock")?.optInt("increment") ?: 0, o.optJSONObject("clock")?.optInt("initial")?.div(60),
        )
    }

    private fun get(url: String, accept: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000; c.readTimeout = 30000
            c.setRequestProperty("Accept", accept); c.setRequestProperty("User-Agent", "ChessLab Android (github.com/deep4footprints-blip/Chess-lab)")
            when (val code = c.responseCode) {
                200 -> return c.inputStream.bufferedReader().readText()
                404 -> throw LichessError("Lichess has nothing under that name or link.")
                429 -> throw LichessError("Lichess asked us to slow down. Try again in a minute.")
                else -> throw LichessError("Lichess answered with error $code.")
            }
        } finally { c.disconnect() }
    }

    fun game(id: String): Game = parse(get("https://lichess.org/game/export/$id?moves=true&clocks=true&evals=false&opening=true", "application/json"))

    fun recent(user: String): List<Game> =
        get("https://lichess.org/api/games/user/${URLEncoder.encode(user.trim(), "UTF-8")}?max=30&moves=true&clocks=true&evals=false&opening=true", "application/x-ndjson")
            .lines().filter { it.isNotBlank() }.mapNotNull { try { parse(it) } catch (_: LichessError) { null } }
}
