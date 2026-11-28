package app.chesslab.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface GameDao {
    /** IGNORE (not REPLACE): re-importing a game must never cascade-delete its analysis. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(game: GameEntity): Long

    @Query("SELECT * FROM games ORDER BY playedAtUtc DESC")
    fun observeAll(): Flow<List<GameEntity>>

    @Query("SELECT * FROM games WHERE gameId = :id")
    suspend fun get(id: String): GameEntity?

    @Query("SELECT * FROM games WHERE gameId = :id")
    fun observe(id: String): Flow<GameEntity?>

    @Query("SELECT COUNT(*) FROM games")
    suspend fun count(): Int

    @Query("UPDATE games SET analysisStatus = :status, analysisBudgetKey = :budgetKey, analysisCompletedAtUtc = :completedAt, analysisError = :error WHERE gameId = :id")
    suspend fun setAnalysis(id: String, status: String, budgetKey: String?, completedAt: Long?, error: String?)

    @Query("UPDATE games SET analysisStatus = 'CANCELLED' WHERE analysisStatus = 'RUNNING'")
    suspend fun resetStaleRunning()

    @Query("DELETE FROM games")
    suspend fun deleteAll()
}

@Dao
interface PositionDao {
    @Insert
    suspend fun insertAll(items: List<PositionEntity>): List<Long>

    @Query("SELECT * FROM positions WHERE gameId = :gameId ORDER BY ply")
    suspend fun forGame(gameId: String): List<PositionEntity>

    @Query("SELECT * FROM positions WHERE gameId = :gameId ORDER BY ply")
    fun observeForGame(gameId: String): Flow<List<PositionEntity>>
}

@Dao
interface AnalysisDao {
    @Insert
    suspend fun insertRun(run: AnalysisRunEntity): Long

    @Insert
    suspend fun insertCandidates(items: List<CandidateLineEntity>)

    @Update
    suspend fun updateRun(run: AnalysisRunEntity)

    /** All completed main/recheck runs of a game, oldest first (callers keep the newest per position). */
    @Query(
        "SELECT r.* FROM analysis_runs r JOIN positions p ON p.positionId = r.positionId " +
            "WHERE p.gameId = :gameId AND r.status = 'COMPLETED' AND r.purpose IN ('main','recheck','terminal') ORDER BY r.analysisId",
    )
    suspend fun completedRunsForGame(gameId: String): List<AnalysisRunEntity>

    @Query(
        "SELECT r.* FROM analysis_runs r JOIN positions p ON p.positionId = r.positionId " +
            "WHERE p.gameId = :gameId AND r.status = 'COMPLETED' AND r.purpose IN ('main','recheck','terminal') ORDER BY r.analysisId",
    )
    fun observeCompletedRunsForGame(gameId: String): Flow<List<AnalysisRunEntity>>

    @Query(
        "SELECT c.* FROM candidate_lines c JOIN analysis_runs r ON r.analysisId = c.analysisId " +
            "JOIN positions p ON p.positionId = r.positionId " +
            "WHERE p.gameId = :gameId AND r.status = 'COMPLETED' AND r.purpose IN ('main','recheck','terminal') ORDER BY c.analysisId, c.rank",
    )
    suspend fun candidatesForGame(gameId: String): List<CandidateLineEntity>

    @Query(
        "SELECT c.* FROM candidate_lines c JOIN analysis_runs r ON r.analysisId = c.analysisId " +
            "JOIN positions p ON p.positionId = r.positionId " +
            "WHERE p.gameId = :gameId AND r.status = 'COMPLETED' AND r.purpose IN ('main','recheck','terminal') ORDER BY c.analysisId, c.rank",
    )
    fun observeCandidatesForGame(gameId: String): Flow<List<CandidateLineEntity>>
}

@Dao
interface MetricsDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDerived(items: List<DerivedMetricsEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMoves(items: List<MoveMetricsEntity>)

    @Query("DELETE FROM move_metrics WHERE gameId = :gameId")
    suspend fun deleteMovesForGame(gameId: String)

    @Query("SELECT * FROM move_metrics WHERE gameId = :gameId ORDER BY ply")
    suspend fun movesForGame(gameId: String): List<MoveMetricsEntity>

    @Query("SELECT * FROM move_metrics WHERE gameId = :gameId ORDER BY ply")
    fun observeMovesForGame(gameId: String): Flow<List<MoveMetricsEntity>>

    @Query("SELECT * FROM move_metrics")
    fun observeAllMoves(): Flow<List<MoveMetricsEntity>>

    @Query("SELECT d.* FROM derived_metrics d JOIN positions p ON p.positionId = d.positionId WHERE p.gameId = :gameId ORDER BY p.ply")
    fun observeDerivedForGame(gameId: String): Flow<List<DerivedMetricsEntity>>

    @Query("SELECT d.* FROM derived_metrics d JOIN positions p ON p.positionId = d.positionId WHERE p.gameId = :gameId ORDER BY p.ply")
    suspend fun derivedForGame(gameId: String): List<DerivedMetricsEntity>
}
