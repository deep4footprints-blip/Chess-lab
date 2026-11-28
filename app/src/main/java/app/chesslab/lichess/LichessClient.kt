package app.chesslab.lichess

import app.chesslab.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Lichess API client. The token travels only in the Authorization header and is never put in
 * a URL, log line or exception message.
 */
class LichessClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS) // NDJSON streams can pause between games
        .build(),
    private val baseUrl: String = "https://lichess.org",
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
) {
    private val userAgent = "ChessLab/${BuildConfig.VERSION_NAME} (Android)"

    private fun request(url: HttpUrl, token: String, ndjson: Boolean): Request = Request.Builder()
        .url(url)
        .header("Authorization", "Bearer $token")
        .header("User-Agent", userAgent)
        .header("Accept", if (ndjson) "application/x-ndjson" else "application/json")
        .build()

    private fun mapStatus(code: Int, retryAfter: Long?): LichessException = when (code) {
        401 -> LichessException(LichessErrorKind.UNAUTHORIZED, "Lichess rejected the token (HTTP 401). It may be invalid, revoked or expired.")
        403 -> LichessException(LichessErrorKind.FORBIDDEN, "The token lacks permission for this request (HTTP 403).")
        404 -> LichessException(LichessErrorKind.NOT_FOUND, "Lichess user not found (HTTP 404).")
        429 -> LichessException(LichessErrorKind.RATE_LIMITED, "Lichess rate limit reached (HTTP 429).", retryAfter)
        in 500..599 -> LichessException(LichessErrorKind.SERVER, "Lichess server error (HTTP $code).")
        else -> LichessException(LichessErrorKind.SERVER, "Unexpected Lichess response (HTTP $code).")
    }

    /** GET /api/account – verifies the token and returns the account. */
    suspend fun account(token: String): LichessAccount = withContext(Dispatchers.IO) {
        val url = "$baseUrl/api/account".toHttpUrl()
        try {
            http.newCall(request(url, token, ndjson = false)).execute().use { resp ->
                if (!resp.isSuccessful) throw mapStatus(resp.code, resp.header("Retry-After")?.toLongOrNull())
                val body = resp.body?.string().orEmpty()
                try {
                    val o = JSONObject(body)
                    LichessAccount(o.getString("id"), o.getString("username"))
                } catch (e: Exception) {
                    throw LichessException(LichessErrorKind.PARSE, "Unexpected response from /api/account.")
                }
            }
        } catch (e: IOException) {
            throw LichessException(LichessErrorKind.NETWORK, "Network error: ${e.javaClass.simpleName}. Check your connection and try again.", cause = e)
        }
    }

    /**
     * GET /game/export/{id} as JSON – one game, no token needed for public games. The token, when
     * present, lets the user fetch their own private games.
     */
    suspend fun exportGame(id: String, token: String?): LichessGame = withContext(Dispatchers.IO) {
        val url = "$baseUrl/game/export/$id".toHttpUrl().newBuilder().apply {
            for ((k, v) in listOf(
                "moves" to "true", "pgnInJson" to "true", "tags" to "true", "clocks" to "true",
                "opening" to "true", "accuracy" to "true", "evals" to "false",
            )) addQueryParameter(k, v)
        }.build()
        val req = Request.Builder().url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .apply { if (!token.isNullOrBlank()) header("Authorization", "Bearer $token") }
            .build()
        try {
            http.newCall(req).execute().use { resp ->
                if (resp.code == 404) throw LichessException(LichessErrorKind.NOT_FOUND, "Lichess game $id not found. Check the link (private games need a connected account).")
                if (!resp.isSuccessful) throw mapStatus(resp.code, resp.header("Retry-After")?.toLongOrNull())
                val body = resp.body?.string().orEmpty()
                try {
                    LichessParser.parse(body) ?: throw IllegalStateException("empty")
                } catch (e: Exception) {
                    throw LichessException(LichessErrorKind.PARSE, "Unexpected response for game $id.")
                }
            }
        } catch (e: IOException) {
            throw LichessException(LichessErrorKind.NETWORK, "Network error: ${e.javaClass.simpleName}. Check your connection and try again.", cause = e)
        }
    }

    fun gamesUrl(username: String, q: GameQuery): HttpUrl {
        val b = "$baseUrl/api/games/user/$username".toHttpUrl().newBuilder()
        q.max?.let { b.addQueryParameter("max", it.toString()) }
        q.sinceMs?.let { b.addQueryParameter("since", it.toString()) }
        q.untilMs?.let { b.addQueryParameter("until", it.toString()) }
        q.rated?.let { b.addQueryParameter("rated", it.toString()) }
        q.perfType?.let { b.addQueryParameter("perfType", it) }
        q.color?.let { b.addQueryParameter("color", it) }
        for ((k, v) in listOf(
            "moves" to "true", "pgnInJson" to "true", "tags" to "true", "clocks" to "true",
            "opening" to "true", "accuracy" to "true", "evals" to "false", "finished" to "true",
            "sort" to "dateDesc",
        )) b.addQueryParameter(k, v)
        return b.build()
    }

    /**
     * Streams games as NDJSON. Every parsed game is handed to [onGame] immediately, so a failure
     * later in the stream never loses games already received. On a mid-stream network failure or
     * HTTP 429 the request is retried (after the server-requested wait) continuing from just
     * before the oldest game already received.
     */
    suspend fun streamGames(
        token: String,
        username: String,
        query: GameQuery,
        onGame: suspend (LichessGame) -> Unit,
        onProgress: (ImportProgress) -> Unit = {},
        maxAttempts: Int = 4,
    ): ImportProgress = withContext(Dispatchers.IO) {
        var received = 0
        var skipped = 0
        var malformed = 0
        var oldestSeen: Long? = null
        var attempt = 0
        while (true) {
            attempt++
            val q = query.copy(
                untilMs = oldestSeen?.let { it - 1 } ?: query.untilMs,
                max = query.max?.let { (it - received).coerceAtLeast(0) },
            )
            if (q.max == 0) break
            try {
                http.newCall(request(gamesUrl(username, q), token, ndjson = true)).execute().use { resp ->
                    if (!resp.isSuccessful) throw mapStatus(resp.code, resp.header("Retry-After")?.toLongOrNull())
                    val source = resp.body?.source() ?: throw LichessException(LichessErrorKind.SERVER, "Empty response body.")
                    while (true) {
                        coroutineContext.ensureActive()
                        val line = source.readUtf8Line() ?: break
                        if (line.isBlank()) continue
                        val game = try {
                            LichessParser.parse(line)
                        } catch (e: Exception) {
                            malformed++
                            onProgress(ImportProgress(received, skipped, malformed, "Skipped a malformed record"))
                            continue
                        } ?: continue
                        oldestSeen = minOf(oldestSeen ?: Long.MAX_VALUE, game.createdAtUtc)
                        received++
                        onGame(game)
                        onProgress(ImportProgress(received, skipped, malformed, "Imported $received games"))
                    }
                }
                break // stream finished normally
            } catch (e: CancellationException) {
                throw e
            } catch (e: LichessException) {
                val retriable = e.kind == LichessErrorKind.RATE_LIMITED || e.kind == LichessErrorKind.SERVER
                if (!retriable || attempt >= maxAttempts) throw e
                val waitSec = if (e.kind == LichessErrorKind.RATE_LIMITED) (e.retryAfterSec ?: 60L) else 5L * attempt
                onProgress(ImportProgress(received, skipped, malformed, "${e.message} Waiting ${waitSec}s before retrying…"))
                sleeper(waitSec * 1000)
            } catch (e: IOException) {
                if (attempt >= maxAttempts) {
                    throw LichessException(LichessErrorKind.NETWORK, "Network error while importing ($received games kept): ${e.javaClass.simpleName}.", cause = e)
                }
                onProgress(ImportProgress(received, skipped, malformed, "Connection lost, retrying…"))
                sleeper(3000L * attempt)
            }
        }
        ImportProgress(received, skipped, malformed, "Import finished")
    }
}
