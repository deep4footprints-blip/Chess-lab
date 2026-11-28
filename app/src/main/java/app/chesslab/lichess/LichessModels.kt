package app.chesslab.lichess

data class LichessAccount(val id: String, val username: String)

data class LichessGame(
    val id: String,
    val rated: Boolean,
    val variant: String,
    val speed: String,
    val createdAtUtc: Long,
    val status: String,
    /** "white", "black" or null for draws/unfinished. */
    val winner: String?,
    val whiteName: String,
    val blackName: String,
    val whiteId: String?,
    val blackId: String?,
    val whiteRating: Int?,
    val blackRating: Int?,
    val whiteRatingDiff: Int?,
    val blackRatingDiff: Int?,
    val whiteAccuracy: Int?,
    val blackAccuracy: Int?,
    val eco: String?,
    val openingName: String?,
    val openingPly: Int?,
    val moves: List<String>,
    val clocksCs: List<Int>,
    val initialSec: Int?,
    val incrementSec: Int?,
    val pgn: String?,
    val initialFen: String?,
    /** Where the game came from when it is not a Lichess game (Chess.com URL, pasted PGN). */
    val sourceUrl: String? = null,
) {
    val url: String get() = sourceUrl ?: "https://lichess.org/$id"

    val result: String
        get() = when {
            winner == "white" -> "1-0"
            winner == "black" -> "0-1"
            status in setOf("created", "started", "aborted", "noStart", "unknownFinish") -> "*"
            else -> "1/2-1/2"
        }
}

data class GameQuery(
    val max: Int? = 100,
    val sinceMs: Long? = null,
    val untilMs: Long? = null,
    val rated: Boolean? = null,
    val perfType: String? = null,
    val color: String? = null,
)

enum class LichessErrorKind { UNAUTHORIZED, FORBIDDEN, NOT_FOUND, RATE_LIMITED, SERVER, NETWORK, PARSE }

class LichessException(val kind: LichessErrorKind, message: String, val retryAfterSec: Long? = null, cause: Throwable? = null) :
    Exception(message, cause)

data class ImportProgress(val received: Int, val skipped: Int, val malformed: Int, val message: String)
