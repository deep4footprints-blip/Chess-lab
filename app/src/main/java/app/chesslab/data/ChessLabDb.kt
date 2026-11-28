package app.chesslab.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        GameEntity::class, PositionEntity::class, AnalysisRunEntity::class,
        CandidateLineEntity::class, DerivedMetricsEntity::class, MoveMetricsEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class ChessLabDb : RoomDatabase() {
    abstract fun games(): GameDao
    abstract fun positions(): PositionDao
    abstract fun analysis(): AnalysisDao
    abstract fun metrics(): MetricsDao

    companion object {
        fun create(context: Context): ChessLabDb =
            Room.databaseBuilder(context.applicationContext, ChessLabDb::class.java, "chesslab.db").build()
    }
}
