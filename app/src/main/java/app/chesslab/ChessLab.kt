package app.chesslab

import android.app.Application
import android.content.Context
import app.chesslab.engine.Stockfish
import app.chesslab.human.Analyst
import app.chesslab.lichess.Game
import app.chesslab.lichess.Lichess
import java.io.File

class ChessLab : Application() {
    val store by lazy { Store(this) }
    val analyst by lazy { Analyst(this) }
    val stockfish by lazy { Stockfish(File(applicationInfo.nativeLibraryDir, "libstockfish.so")) }

    override fun onCreate() { super.onCreate(); store.clearOldApp() }
}

/** What the app remembers: your Lichess name and the games you opened. */
class Store(private val c: Context) {
    private val prefs = c.getSharedPreferences("lab2", Context.MODE_PRIVATE)
    private val dir = File(c.filesDir, "games").apply { mkdirs() }

    var user: String get() = prefs.getString("user", "")!!; set(v) { prefs.edit().putString("user", v).apply() }
    var engine: Boolean get() = prefs.getBoolean("engine", true); set(v) { prefs.edit().putBoolean("engine", v).apply() }

    fun keep(g: Game) {
        File(dir, g.id + ".json").writeText(g.raw)
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(60)?.forEach { it.delete() }
    }

    fun opened(): List<Game> = dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }
        .mapNotNull { f -> try { Lichess.parse(f.readText()) } catch (_: Exception) { null } }

    /** The first version of Chess Lab stored a database and a token this one does not use. */
    fun clearOldApp() {
        if (prefs.getBoolean("cleared", false)) return
        c.databaseList().forEach { c.deleteDatabase(it) }
        File(c.applicationInfo.dataDir, "shared_prefs").listFiles()?.map { it.name.removeSuffix(".xml") }?.filter { it != "lab2" }?.forEach { c.deleteSharedPreferences(it) }
        prefs.edit().putBoolean("cleared", true).apply()
    }
}
