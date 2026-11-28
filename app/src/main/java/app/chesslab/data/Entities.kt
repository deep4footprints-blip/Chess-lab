package app.chesslab.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "games")
data class GameEntity(
    @PrimaryKey val gameId: String,
    val lichessUrl: String,
    val playedAtUtc: Long,
    val white: String,
    val black: String,
    val whiteRating: Int?,
    val blackRating: Int?,
    val whiteRatingDiff: Int?,
    val blackRatingDiff: Int?,
    /** "WHITE" or "BLACK" – the connected user's colour. */
    val userColor: String,
    /** "1-0", "0-1", "1/2-1/2" or "*". */
    val result: String,
    val termination: String,
    val rated: Boolean,
    val speed: String,
    val variant: String,
    val initialSec: Int?,
    val incrementSec: Int?,
    val openingName: String?,
    val eco: String?,
    val openingPly: Int?,
    val pgn: String?,
    /** Space-separated SAN as supplied by Lichess. */
    val movesSan: String,
    /** Comma-separated centiseconds remaining after each ply; empty when clocks are absent. */
    val clocksCs: String,
    val initialFen: String?,
    /** Lichess-provided accuracy for the user (source data, kept separate from Chess Lab metrics). */
    val lichessAccuracy: Int?,
    val importedAtUtc: Long,
    val sourceVersion: Int,
    /** NONE, RUNNING, DONE, FAILED, CANCELLED. */
    val analysisStatus: String = "NONE",
    val analysisBudgetKey: String? = null,
    val analysisCompletedAtUtc: Long? = null,
    val analysisError: String? = null,
)

@Entity(
    tableName = "positions",
    foreignKeys = [ForeignKey(GameEntity::class, ["gameId"], ["gameId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["gameId", "ply"], unique = true)],
)
data class PositionEntity(
    @PrimaryKey(autoGenerate = true) val positionId: Long = 0,
    val gameId: String,
    /** 0 = start position. */
    val ply: Int,
    val fen: String,
    val san: String?,
    val uci: String?,
    val clockBeforeCs: Int?,
    val clockAfterCs: Int?,
    val sideToMove: String,
    val phase: String,
)

@Entity(
    tableName = "analysis_runs",
    foreignKeys = [ForeignKey(PositionEntity::class, ["positionId"], ["positionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("positionId")],
)
data class AnalysisRunEntity(
    @PrimaryKey(autoGenerate = true) val analysisId: Long = 0,
    val positionId: Long,
    val engineName: String,
    val engineVersion: String,
    val binaryHash: String?,
    val optionsJson: String,
    val depthLimit: Int?,
    val nodesLimit: Long?,
    val movetimeMs: Long?,
    val multiPv: Int,
    val startedAtUtc: Long,
    val completedAtUtc: Long?,
    /** COMPLETED or FAILED. */
    val status: String,
    val error: String?,
    val budgetKey: String,
    /** main, recheck, manual or terminal (no engine involved). */
    val purpose: String,
)

@Entity(
    tableName = "candidate_lines",
    foreignKeys = [ForeignKey(AnalysisRunEntity::class, ["analysisId"], ["analysisId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("analysisId")],
)
data class CandidateLineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val analysisId: Long,
    val rank: Int,
    val firstUci: String,
    val firstSan: String?,
    val pvUci: String,
    val pvSan: String?,
    /** "CP" or "MATE"; value is from WHITE's perspective. */
    val scoreKind: String,
    val scoreValue: Int,
    /** WDL permille from WHITE's perspective, or null if the engine did not report it. */
    val wdlW: Int?,
    val wdlD: Int?,
    val wdlL: Int?,
    val depth: Int,
    val selDepth: Int,
    val nodes: Long,
    val timeMs: Long,
)

@Entity(
    tableName = "derived_metrics",
    foreignKeys = [ForeignKey(PositionEntity::class, ["positionId"], ["positionId"], onDelete = ForeignKey.CASCADE)],
)
data class DerivedMetricsEntity(
    @PrimaryKey val positionId: Long,
    val analysisId: Long,
    val metricVersion: String,
    /** Expected score of the top line from White's perspective. */
    val esWhite: Double?,
    val esSource: String,
    val candidateSpread: Double?,
    val topTwoGap: Double?,
    val sharpnessA: Double?,
    val sharpnessARange: Double?,
    val entropy: Double?,
    val calculatedAtUtc: Long,
)

@Entity(
    tableName = "move_metrics",
    primaryKeys = ["gameId", "ply"],
    foreignKeys = [ForeignKey(GameEntity::class, ["gameId"], ["gameId"], onDelete = ForeignKey.CASCADE)],
)
data class MoveMetricsEntity(
    val gameId: String,
    val ply: Int,
    val playerColor: String,
    val playedUci: String,
    val playedSan: String,
    val bestUci: String,
    val bestSan: String?,
    val esBest: Double,
    val esPlayed: Double,
    val esSource: String,
    val lossEs: Double,
    val cpl: Double?,
    val accuracy: Double,
    val label: String,
    val playedRank: Int?,
    val sharpnessBefore: Double?,
    val sharpnessAfter: Double?,
    val deltaSharpness: Double?,
    val topTwoGapBefore: Double?,
    val candidateSpreadBefore: Double?,
    val phase: String,
    val isMateTransition: Boolean,
    val moveTimeCs: Int?,
    val clockRemainingCs: Int?,
    val timeTrouble: Boolean,
    val rechecked: Boolean,
    val metricVersion: String,
    val calculatedAtUtc: Long,
)
