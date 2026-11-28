package app.chesslab.ui

import app.chesslab.data.CandidateLineEntity
import app.chesslab.data.DerivedMetricsEntity
import app.chesslab.data.GameEntity
import app.chesslab.domain.Color
import app.chesslab.domain.GamePhase
import app.chesslab.domain.MoveLabel
import app.chesslab.insight.EngineLine
import app.chesslab.insight.GameMeta
import app.chesslab.insight.MoveFacts

fun CandidateLineEntity.toLine(): EngineLine? {
    if (firstUci == "(none)" || pvUci.isBlank()) return null
    return EngineLine(
        pvUci = pvUci.split(' ').filter { it.isNotBlank() },
        pvSan = pvSan?.split(' ')?.filter { it.isNotBlank() }.orEmpty(),
        cpWhite = if (scoreKind == "CP") scoreValue else null,
        mateWhite = if (scoreKind == "MATE" && scoreValue != 0) scoreValue else null,
    )
}

fun GameEntity.toMeta() = GameMeta(
    white = white, black = black, whiteRating = whiteRating, blackRating = blackRating,
    result = result, termination = termination, opening = openingName, eco = eco, speed = speed,
)

/** Assembles the commentary inputs for every ply from stored positions, engine lines and metrics. */
fun buildFacts(u: GameUi, derived: Map<Int, DerivedMetricsEntity>, book: Map<Int, app.chesslab.insight.BookInfo> = emptyMap()): List<MoveFacts> {
    val out = ArrayList<MoveFacts>(u.plyCount)
    for (ply in 1..u.plyCount) {
        val pos = u.positions[ply]
        val pre = u.positions[ply - 1]
        val uci = pos.uci ?: continue
        val m = u.moveByPly[ply]
        out += MoveFacts(
            ply = ply,
            mover = Color.valueOf(pre.sideToMove),
            san = pos.san.orEmpty(),
            uci = uci,
            fenBefore = pre.fen,
            fenAfter = pos.fen,
            phase = runCatching { GamePhase.valueOf(m?.phase ?: pre.phase) }.getOrDefault(GamePhase.MIDDLEGAME),
            label = m?.label?.let { runCatching { MoveLabel.valueOf(it) }.getOrNull() },
            lossEs = m?.lossEs,
            accuracy = m?.accuracy,
            esBeforeWhite = derived[ply - 1]?.esWhite,
            esAfterWhite = derived[ply]?.esWhite,
            best = u.candsByPly[ply - 1]?.firstOrNull()?.toLine(),
            reply = u.candsByPly[ply]?.firstOrNull()?.toLine(),
            topTwoGap = m?.topTwoGapBefore,
            playedRank = m?.playedRank,
            moveTimeCs = m?.moveTimeCs,
            clockAfterCs = pos.clockAfterCs,
            timeTrouble = m?.timeTrouble ?: false,
            prevUci = pre.uci,
            second = u.candsByPly[ply - 1]?.getOrNull(1)?.toLine(),
            book = book[ply],
        )
    }
    return out
}
