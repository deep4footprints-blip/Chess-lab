package com.chesslab.data

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class LichessGame(
    val id: String,
    val title: String,
    val moves: String,
    val speed: String,
    val opening: String
)

class LichessClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private fun get(url: String, token: String, accept: String = "application/json"): String {
        val request = Request.Builder().url(url)
            .header("Authorization", "Bearer $token")
            .header("User-Agent", "ChessLab Android app")
            .header("Accept", accept).build()
        http.newCall(request).execute().use { response ->
            if (response.code == 429) error("Lichess rate limit reached. Wait at least 60 seconds and retry.")
            if (!response.isSuccessful) {
                val detail = response.body?.string()?.take(300)?.replace(Regex("\\s+"), " ").orEmpty()
                error("Lichess returned HTTP ${response.code}: ${response.message}. ${detail}")
            }
            return response.body?.string() ?: ""
        }
    }

    fun verify(token: String): String {
        val json = JSONObject(get("https://lichess.org/api/account", token))
        return json.optString("username", "Lichess user")
    }

    fun games(username: String, token: String, max: Int): List<LichessGame> {
        val url = "https://lichess.org/api/games/user/${username}?max=${max}&moves=true&pgnInJson=true&opening=true&finished=true"
        return get(url, token, "application/x-ndjson").lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                runCatching {
                    val j = JSONObject(line)
                    val players = j.optJSONObject("players") ?: JSONObject()
                    val white = players.optJSONObject("white")?.optJSONObject("user")?.optString("name") ?: "White"
                    val black = players.optJSONObject("black")?.optJSONObject("user")?.optString("name") ?: "Black"
                    val winner = j.optString("winner", "")
                    val score = when (winner) { "white" -> "1-0"; "black" -> "0-1"; else -> "½-½" }
                    val opening = j.optJSONObject("opening")?.optString("name").orEmpty()
                    LichessGame(j.optString("id"), "$white vs $black · $score", j.optString("moves"), j.optString("speed"), opening)
                }.getOrNull()
            }.toList()
    }
}
