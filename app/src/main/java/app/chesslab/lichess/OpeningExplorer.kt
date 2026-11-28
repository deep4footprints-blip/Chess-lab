package app.chesslab.lichess

import android.content.Context
import app.chesslab.BuildConfig
import app.chesslab.insight.BookInfo
import app.chesslab.insight.BookMove
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Result of looking a game up in the Lichess masters database. */
data class BookResult(val byPly: Map<Int, BookInfo>, val note: String?)

/**
 * Lichess opening explorer (masters database). Since 2025 the explorer requires a Lichess token,
 * so this only runs when the user has connected an account. Results are cached per game.
 */
class OpeningExplorer(
    private val context: Context,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build(),
) {
    private val ua = "ChessLab/${BuildConfig.VERSION_NAME} (Android)"
    private fun cacheFile(gameId: String) = File(File(context.filesDir, "book").apply { mkdirs() }, "${gameId.replace(Regex("[^A-Za-z0-9_-]"), "_")}.json")

    /** [moves] are the game's UCI moves from the standard start position. */
    suspend fun lookup(gameId: String, moves: List<String>, token: String?, maxPlies: Int = 30): BookResult = withContext(Dispatchers.IO) {
        readCache(gameId)?.let { return@withContext it }
        if (token.isNullOrBlank()) return@withContext BookResult(emptyMap(), "Connect your Lichess account to see opening theory from master games.")
        val out = LinkedHashMap<Int, BookInfo>()
        var note: String? = null
        try {
            for (i in 0 until minOf(maxPlies, moves.size)) {
                val url = "https://explorer.lichess.ovh/masters".toHttpUrl().newBuilder()
                    .addQueryParameter("fen", "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1")
                    .apply { if (i > 0) addQueryParameter("play", moves.take(i).joinToString(",")) }
                    .addQueryParameter("moves", "12").addQueryParameter("topGames", "0")
                    .build()
                val req = Request.Builder().url(url).header("Authorization", "Bearer $token").header("User-Agent", ua).build()
                val body = http.newCall(req).execute().use { r ->
                    when (r.code) {
                        200 -> r.body?.string().orEmpty()
                        401, 403 -> { note = "Lichess refused the opening-explorer request – reconnect your account."; null }
                        429 -> { note = "Lichess opening explorer is rate-limiting requests; theory shown is partial."; null }
                        else -> { note = "Opening explorer unavailable (HTTP ${r.code})."; null }
                    }
                } ?: break
                val o = JSONObject(body)
                val total = o.optLong("white") + o.optLong("draws") + o.optLong("black")
                val list = ArrayList<BookMove>()
                val arr: JSONArray = o.optJSONArray("moves") ?: JSONArray()
                for (k in 0 until arr.length()) {
                    val mv = arr.getJSONObject(k)
                    list += BookMove(mv.getString("uci"), mv.getString("san"), mv.optLong("white") + mv.optLong("draws") + mv.optLong("black"))
                }
                val name = o.optJSONObject("opening")?.optString("name")?.takeIf { it.isNotBlank() }
                val info = BookInfo(total, list, name, moves[i])
                out[i + 1] = info
                if (!info.inBook) break // the game has left theory; this ply records where
                delay(120)
            }
        } catch (e: Exception) {
            note = "Opening explorer unavailable: ${e.javaClass.simpleName}."
        }
        val result = BookResult(out, note)
        if (note == null && out.isNotEmpty()) writeCache(gameId, result)
        result
    }

    private fun writeCache(gameId: String, r: BookResult) {
        val arr = JSONArray()
        for ((ply, b) in r.byPly) {
            arr.put(
                JSONObject().put("ply", ply).put("total", b.totalGames).put("name", b.openingName ?: JSONObject.NULL).put("played", b.playedUci)
                    .put("moves", JSONArray().apply { b.moves.forEach { put(JSONObject().put("uci", it.uci).put("san", it.san).put("games", it.games)) } }),
            )
        }
        runCatching { cacheFile(gameId).writeText(arr.toString()) }
    }

    private fun readCache(gameId: String): BookResult? {
        val f = cacheFile(gameId)
        if (!f.exists()) return null
        return runCatching {
            val arr = JSONArray(f.readText())
            val map = LinkedHashMap<Int, BookInfo>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val mv = o.getJSONArray("moves")
                val moves = (0 until mv.length()).map { k -> mv.getJSONObject(k).let { BookMove(it.getString("uci"), it.getString("san"), it.getLong("games")) } }
                map[o.getInt("ply")] = BookInfo(o.getLong("total"), moves, if (o.isNull("name")) null else o.getString("name"), o.getString("played"))
            }
            BookResult(map, null)
        }.getOrNull()
    }
}
