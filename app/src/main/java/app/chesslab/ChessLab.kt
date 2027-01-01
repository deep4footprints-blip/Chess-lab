package app.chesslab

import android.app.Application
import android.content.Context
import app.chesslab.engine.Stockfish
import app.chesslab.insight.Ask
import app.chesslab.human.Analyst
import app.chesslab.lichess.Game
import app.chesslab.lichess.Lichess
import app.chesslab.review.Review
import app.chesslab.review.Reviewer
import java.io.File

class ChessLab : Application() {
    val store by lazy { Store(this) }
    val analyst by lazy { Analyst(this) }
    val stockfish by lazy { Stockfish(File(applicationInfo.nativeLibraryDir, "libstockfish.so")) }

    val sounds by lazy { Sounds(this) { store.sound } }

    override fun onCreate() { super.onCreate(); store.clearOldApp(); sounds }
}

/** What the app remembers: your Lichess name and the games you opened. */
class Store(private val c: Context) {
    private val prefs = c.getSharedPreferences("lab2", Context.MODE_PRIVATE)
    private val dir = File(c.filesDir, "games").apply { mkdirs() }

    var user: String get() = prefs.getString("user", "")!!; set(v) { prefs.edit().putString("user", v).apply() }
    var engine: Boolean get() = prefs.getBoolean("engine", true); set(v) { prefs.edit().putBoolean("engine", v).apply() }

    var sound: Boolean get() = prefs.getBoolean("sound", true); set(v) { prefs.edit().putBoolean("sound", v).apply() }

    /** Right and asked, for each question of the position exercise, over all games. */
    fun skill(q: Ask): Pair<Int, Int> = prefs.getInt("read-${q.name}-right", 0) to prefs.getInt("read-${q.name}-asked", 0)
    fun mark(q: Ask, right: Boolean) { val (a, b) = skill(q); prefs.edit().putInt("read-${q.name}-right", a + if (right) 1 else 0).putInt("read-${q.name}-asked", b + 1).apply() }

    private val reviews = File(c.filesDir, "reviews").apply { mkdirs() }
    fun review(g: Game): Review? = File(reviews, g.id + ".json").takeIf { it.exists() }?.let { Reviewer.load(g, it.readText()) }
    fun keep(g: Game, r: Review) {
        File(reviews, g.id + ".json").writeText(Reviewer.save(r))
        reviews.listFiles()?.sortedByDescending { it.lastModified() }?.drop(200)?.forEach { it.delete() }
    }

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
