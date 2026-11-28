package app.chesslab.source

import app.chesslab.BuildConfig
import app.chesslab.lichess.LichessGame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class ChessComException(message: String) : Exception(message)

/**
 * Chess.com has no public "game by id" endpoint. The game page's callback gives the players and
 * date; the full PGN (with clocks) then comes from the official monthly archive of the White player.
 */
class ChessComClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build(),
) {
    private val ua = "ChessLab/${BuildConfig.VERSION_NAME} (Android; personal game analysis)"

    private fun get(url: String): Pair<Int, String> {
        val req = Request.Builder().url(url).header("User-Agent", ua).header("Accept", "application/json").build()
        http.newCall(req).execute().use { r -> return r.code to (r.body?.string().orEmpty()) }
    }

    suspend fun fetch(link: GameLink.ChessCom): LichessGame = withContext(Dispatchers.IO) {
        val kind = if (link.daily) "daily" else "live"
        val pageUrl = "https://www.chess.com/game/$kind/${link.id}"
        try {
            val (code, body) = get("https://www.chess.com/callback/$kind/game/${link.id}")
            if (code != 200) throw ChessComException("Chess.com did not return game ${link.id} (HTTP $code). Paste the PGN instead (Share → PGN).")
            val headers = JSONObject(body).optJSONObject("game")?.optJSONObject("pgnHeaders")
                ?: throw ChessComException("Chess.com returned an unexpected response. Paste the PGN instead.")
            val white = headers.optString("White").takeIf { it.isNotBlank() }
                ?: throw ChessComException("Chess.com did not name the players. Paste the PGN instead.")
            val black = headers.optString("Black")
            val date = headers.optString("Date") // yyyy.MM.dd
            val parts = date.split('.').mapNotNull { it.toIntOrNull() }
            if (parts.size < 2) throw ChessComException("Chess.com did not give the game date. Paste the PGN instead.")
            val (y, m) = parts[0] to parts[1]
            val tried = ArrayList<String>()
            for (player in listOf(white, black).filter { it.isNotBlank() }) {
                for (step in 0..1) {
                    val yy = if (m + step > 12) y + 1 else y
                    val mm = if (m + step > 12) 1 else m + step
                    val archive = "https://api.chess.com/pub/player/${player.lowercase()}/games/$yy/${"%02d".format(mm)}"
                    tried += archive
                    val (ac, ab) = get(archive)
                    if (ac != 200) continue
                    val games = JSONObject(ab).optJSONArray("games") ?: continue
                    for (i in 0 until games.length()) {
                        val g = games.getJSONObject(i)
                        if (g.optString("url").trimEnd('/').endsWith("/${link.id}")) {
                            val pgnText = g.optString("pgn")
                            if (pgnText.isBlank()) throw ChessComException("Chess.com archive has no PGN for this game.")
                            return@withContext PgnParser.toGame(PgnParser.parse(pgnText), "cc-", pageUrl, link.id)
                        }
                    }
                }
            }
            throw ChessComException("Game ${link.id} is not in the players' public archives yet. Paste the PGN instead (Share → PGN).")
        } catch (e: IOException) {
            throw ChessComException("Network error reaching Chess.com: ${e.javaClass.simpleName}.")
        } catch (e: org.json.JSONException) {
            throw ChessComException("Chess.com returned data Chess Lab could not read. Paste the PGN instead.")
        }
    }
}
