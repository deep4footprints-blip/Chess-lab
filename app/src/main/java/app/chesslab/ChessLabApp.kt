package app.chesslab

import android.app.Application
import app.chesslab.analysis.AnalysisCoordinator
import app.chesslab.data.ChessLabDb
import app.chesslab.data.GameRepository
import app.chesslab.data.SettingsStore
import app.chesslab.data.TokenStore
import app.chesslab.engine.EngineManager
import app.chesslab.lichess.LichessClient
import app.chesslab.lichess.OpeningExplorer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(app: Application) {
    val db = ChessLabDb.create(app)
    val tokens = TokenStore(app)
    val settings = SettingsStore(app)
    val lichess = LichessClient()
    val repo = GameRepository(db, lichess, tokens)
    val engine = EngineManager(app)
    val coordinator = AnalysisCoordinator(app, db, engine, settings, repo)
    val explorer = OpeningExplorer(app)
}

class ChessLabApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        // A process restart means any job that was RUNNING was interrupted; partial results are kept
        // and the analysis resumes from the stored positions when the user starts it again.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { container.db.games().resetStaleRunning() }
    }
}
