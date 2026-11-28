package app.chesslab.data

import app.chesslab.chess.ChessSupport
import app.chesslab.domain.ClockUtil
import app.chesslab.domain.Phase
import app.chesslab.lichess.GameQuery
import app.chesslab.lichess.ImportProgress
import app.chesslab.lichess.LichessClient
import app.chesslab.lichess.LichessException
import app.chesslab.lichess.LichessErrorKind
import app.chesslab.lichess.LichessGame
import app.chesslab.source.ChessComClient
import app.chesslab.source.GameLink
import app.chesslab.source.PgnParser
import kotlinx.coroutines.flow.Flow

data class ImportResult(
    val newGames: Int,
    val alreadyStored: Int,
    val unsupported: Int,
    val malformed: Int,
    val notUsers: Int,
)

class GameRepository(
    private val db: ChessLabDb,
    private val lichess: LichessClient,
    private val tokens: TokenStore,
    private val chessCom: ChessComClient = ChessComClient(),
) {
    val games: Flow<List<GameEntity>> = db.games().observeAll()

    suspend fun connect(token: String): String {
        val account = lichess.account(token.trim())
        tokens.save(token.trim(), account.username)
        return account.username
    }

    fun disconnect() = tokens.clear()
    fun username(): String? = tokens.username()
    fun isConnected(): Boolean = tokens.token() != null && tokens.username() != null

    suspend fun importGames(query: GameQuery, onProgress: (ImportProgress) -> Unit): ImportResult {
        val token = tokens.token() ?: throw LichessException(LichessErrorKind.UNAUTHORIZED, "Not connected to Lichess.")
        val username = tokens.username() ?: throw LichessException(LichessErrorKind.UNAUTHORIZED, "Not connected to Lichess.")
        var fresh = 0
        var existing = 0
        var unsupported = 0
        var notUsers = 0
        val last = lichess.streamGames(token, username, query, onGame = { g ->
            val entity = toEntity(g, username)
            when {
                entity == null && g.variant !in SUPPORTED_VARIANTS -> unsupported++
                entity == null -> notUsers++
                db.games().insertIgnore(entity) == -1L -> existing++
                else -> fresh++
            }
        }, onProgress = onProgress)
        return ImportResult(fresh, existing, unsupported, last.malformed, notUsers)
    }

    /**
     * Imports exactly one game from a link or pasted PGN (no Lichess account needed for public
     * games). Returns the stored game id; an already-stored game is reused as is.
     */
    suspend fun importLink(link: GameLink): String {
        val g: LichessGame = when (link) {
            is GameLink.Lichess -> lichess.exportGame(link.id, tokens.token())
            is GameLink.ChessCom -> chessCom.fetch(link)
            is GameLink.Pgn -> PgnParser.toGame(PgnParser.parse(link.text), "pgn-", null)
        }
        if (g.variant !in SUPPORTED_VARIANTS) throw IllegalArgumentException("Variant '${g.variant}' is not supported – only standard chess.")
        if (g.moves.isEmpty()) throw IllegalArgumentException("This game has no moves to analyse.")
        val replay = ChessSupport.replay(g.initialFen ?: ChessSupport.START_FEN, g.moves)
        if (replay.error != null) throw IllegalArgumentException("Could not read the moves: ${replay.error}")
        db.games().get(g.id)?.let { return it.gameId }
        val u = tokens.username()?.lowercase()
        val color = when {
            u != null && (g.whiteId == u || g.whiteName.lowercase() == u) -> "WHITE"
            u != null && (g.blackId == u || g.blackName.lowercase() == u) -> "BLACK"
            link is GameLink.Lichess && link.color == "black" -> "BLACK"
            else -> "WHITE"
        }
        db.games().insertIgnore(entityFor(g, color))
        return g.id
    }

    private fun entityFor(g: LichessGame, color: String) = GameEntity(
        gameId = g.id, lichessUrl = g.url, playedAtUtc = g.createdAtUtc,
        white = g.whiteName, black = g.blackName,
        whiteRating = g.whiteRating, blackRating = g.blackRating,
        whiteRatingDiff = g.whiteRatingDiff, blackRatingDiff = g.blackRatingDiff,
        userColor = color, result = g.result, termination = g.status, rated = g.rated,
        speed = g.speed, variant = g.variant, initialSec = g.initialSec, incrementSec = g.incrementSec,
        openingName = g.openingName, eco = g.eco, openingPly = g.openingPly, pgn = g.pgn,
        movesSan = g.moves.joinToString(" "), clocksCs = g.clocksCs.joinToString(","),
        initialFen = g.initialFen,
        lichessAccuracy = if (color == "WHITE") g.whiteAccuracy else g.blackAccuracy,
        importedAtUtc = System.currentTimeMillis(), sourceVersion = SOURCE_VERSION,
    )

    private fun toEntity(g: LichessGame, username: String): GameEntity? {
        if (g.variant !in SUPPORTED_VARIANTS) return null
        if (g.variant == "fromPosition" && g.initialFen == null) return null
        if (g.moves.isEmpty()) return null
        val u = username.lowercase()
        val color = when {
            g.whiteId == u || g.whiteName.lowercase() == u -> "WHITE"
            g.blackId == u || g.blackName.lowercase() == u -> "BLACK"
            else -> return null
        }
        return entityFor(g, color)
    }

    /** Replays the game once and stores every position; later calls return the stored rows. */
    suspend fun ensurePositions(game: GameEntity): List<PositionEntity> {
        val existing = db.positions().forGame(game.gameId)
        if (existing.isNotEmpty()) return existing
        val startFen = game.initialFen ?: ChessSupport.START_FEN
        val replay = ChessSupport.replay(startFen, game.movesSan.split(' ').filter { it.isNotBlank() })
        if (replay.error != null) throw IllegalStateException("Game ${game.gameId}: ${replay.error}")
        val clocks = game.clocks()
        val rows = ArrayList<PositionEntity>(replay.plies.size + 1)
        rows += PositionEntity(
            gameId = game.gameId, ply = 0, fen = startFen, san = null, uci = null,
            clockBeforeCs = null, clockAfterCs = null,
            sideToMove = ChessSupport.sideToMove(startFen).name, phase = Phase.fromFen(startFen).name,
        )
        for ((i, p) in replay.plies.withIndex()) {
            val ply = i + 1
            rows += PositionEntity(
                gameId = game.gameId, ply = ply, fen = p.fenAfter, san = p.san, uci = p.uci,
                clockBeforeCs = ClockUtil.before(clocks, ply, game.initialSec),
                clockAfterCs = ClockUtil.after(clocks, ply),
                sideToMove = ChessSupport.sideToMove(p.fenAfter).name, phase = Phase.fromFen(p.fenAfter).name,
            )
        }
        db.positions().insertAll(rows)
        return db.positions().forGame(game.gameId)
    }

    suspend fun deleteAllData() = db.games().deleteAll()

    companion object {
        val SUPPORTED_VARIANTS = setOf("standard", "fromPosition")
        const val SOURCE_VERSION = 1
    }
}
