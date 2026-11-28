package app.chesslab.export

import app.chesslab.data.CandidateLineEntity
import app.chesslab.data.GameEntity
import app.chesslab.data.MoveMetricsEntity
import app.chesslab.data.PositionEntity
import app.chesslab.data.toDomain
import app.chesslab.domain.Score
import app.chesslab.domain.ScoreKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Builds export models strictly from stored rows so exports always match stored analysis. */
object ExportBuilder {
    fun build(
        game: GameEntity,
        positions: List<PositionEntity>,
        moves: Map<Int, MoveMetricsEntity>,
        topLineByPlyRank1: Map<Int, CandidateLineEntity>,
        engineLabel: String?,
        metricVersion: String?,
    ): ExportGame {
        val d = Date(game.playedAtUtc)
        val dateFmt = SimpleDateFormat("yyyy.MM.dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val plies = positions.filter { it.ply > 0 }.map { p ->
            val m = moves[p.ply]
            val after = topLineByPlyRank1[p.ply]?.let { Score(ScoreKind.valueOf(it.scoreKind), it.scoreValue) }
            val best = m?.bestSan
            ExportPly(
                ply = p.ply, san = p.san.orEmpty(), uci = p.uci.orEmpty(),
                clockAfterCs = p.clockAfterCs,
                moveTimeCs = m?.moveTimeCs,
                evalAfter = after,
                bestSan = best,
                metric = m?.toDomain(),
            )
        }
        return ExportGame(
            gameId = game.gameId, url = game.lichessUrl, white = game.white, black = game.black,
            whiteElo = game.whiteRating, blackElo = game.blackRating, result = game.result,
            dateUtc = dateFmt.format(d), timeUtc = timeFmt.format(d),
            eco = game.eco, opening = game.openingName,
            timeControl = game.initialSec?.let { "$it+${game.incrementSec ?: 0}" },
            termination = game.termination, rated = game.rated, speed = game.speed, userColor = game.userColor,
            engine = engineLabel, budgetKey = game.analysisBudgetKey, metricVersion = metricVersion, plies = plies,
        )
    }
}
