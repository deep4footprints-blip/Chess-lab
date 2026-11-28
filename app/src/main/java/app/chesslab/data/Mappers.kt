package app.chesslab.data

import app.chesslab.domain.Candidate
import app.chesslab.domain.Color
import app.chesslab.domain.EsSource
import app.chesslab.domain.GamePhase
import app.chesslab.domain.MoveLabel
import app.chesslab.domain.MoveMetric
import app.chesslab.domain.Score
import app.chesslab.domain.ScoreKind
import app.chesslab.domain.Wdl

fun CandidateLineEntity.toDomain(): Candidate = Candidate(
    rank = rank,
    uci = firstUci,
    pv = if (pvUci.isBlank()) emptyList() else pvUci.split(' '),
    whiteScore = Score(ScoreKind.valueOf(scoreKind), scoreValue),
    whiteWdl = if (wdlW != null && wdlD != null && wdlL != null) Wdl(wdlW, wdlD, wdlL) else null,
    depth = depth, selDepth = selDepth, nodes = nodes, timeMs = timeMs,
)

fun Candidate.toEntity(analysisId: Long, firstSan: String?, pvSan: List<String>): CandidateLineEntity = CandidateLineEntity(
    analysisId = analysisId, rank = rank, firstUci = uci, firstSan = firstSan,
    pvUci = pv.joinToString(" "), pvSan = pvSan.joinToString(" ").ifEmpty { null },
    scoreKind = whiteScore.kind.name, scoreValue = whiteScore.value,
    wdlW = whiteWdl?.w, wdlD = whiteWdl?.d, wdlL = whiteWdl?.l,
    depth = depth, selDepth = selDepth, nodes = nodes, timeMs = timeMs,
)

fun MoveMetricsEntity.toDomain(): MoveMetric = MoveMetric(
    ply = ply, player = Color.valueOf(playerColor), playedUci = playedUci, bestUci = bestUci,
    esBest = esBest, esPlayed = esPlayed, esSource = EsSource.valueOf(esSource), lossEs = lossEs,
    cpl = cpl, accuracy = accuracy, label = MoveLabel.valueOf(label), playedRank = playedRank,
    sharpnessBefore = sharpnessBefore, sharpnessAfter = sharpnessAfter, deltaSharpness = deltaSharpness,
    topTwoGapBefore = topTwoGapBefore, candidateSpreadBefore = candidateSpreadBefore,
    phase = GamePhase.valueOf(phase), isMateTransition = isMateTransition,
)

fun GameEntity.userColorEnum(): Color = Color.valueOf(userColor)

/** 1.0 win, 0.5 draw, 0.0 loss from the user's perspective; null for unfinished games. */
fun GameEntity.userScore(): Double? = when (result) {
    "1-0" -> if (userColor == "WHITE") 1.0 else 0.0
    "0-1" -> if (userColor == "BLACK") 1.0 else 0.0
    "1/2-1/2" -> 0.5
    else -> null
}

fun GameEntity.opponentName(): String = if (userColor == "WHITE") black else white
fun GameEntity.opponentRating(): Int? = if (userColor == "WHITE") blackRating else whiteRating
fun GameEntity.userRating(): Int? = if (userColor == "WHITE") whiteRating else blackRating
fun GameEntity.clocks(): List<Int> = if (clocksCs.isBlank()) emptyList() else clocksCs.split(',').mapNotNull { it.toIntOrNull() }
