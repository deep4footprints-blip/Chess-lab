package app.chesslab.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Lichess token in Keystore-backed encrypted storage. Never logged, exported or placed in URLs. */
class TokenStore(private val context: Context) {
    private fun open() = EncryptedSharedPreferences.create(
        context,
        "chesslab_secure",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    private val prefs by lazy {
        try {
            open()
        } catch (e: Exception) {
            // Keystore invalidated (restore, lock-screen change): the stored token is unreadable. Start clean.
            context.deleteSharedPreferences("chesslab_secure")
            open()
        }
    }

    fun token(): String? = prefs.getString("token", null)
    fun username(): String? = prefs.getString("username", null)
    fun save(token: String, username: String) { prefs.edit().putString("token", token).putString("username", username).apply() }
    fun clear() { prefs.edit().clear().apply() }
}

/** Speed presets: a per-position time cap plus a depth cap; whichever is reached first stops the search. */
enum class SpeedPreset(val label: String, val depth: Int, val movetimeMs: Long, val multiPv: Int, val note: String) {
    FAST("Fast", 16, 250, 2, "≈ 20–40 s per game"),
    BALANCED("Balanced", 20, 600, 3, "≈ 1 min per game"),
    DEEP("Deep", 24, 1500, 3, "≈ 2–4 min per game"),
}

data class EngineSettings(
    /** Depth cap. */
    val depth: Int,
    val multiPv: Int,
    val threads: Int,
    val hashMb: Int,
    val recheck: Boolean,
    val recheckExtraDepth: Int = 4,
    /** Time cap per position in milliseconds. */
    val movetimeMs: Long = 600,
) {
    /** Identifies search budget + options; positions are only compared when this is equal. */
    fun budgetKey(depthOverride: Int? = null, movetimeOverride: Long? = null) =
        "d${depthOverride ?: depth}/mt${movetimeOverride ?: movetimeMs}/mpv$multiPv/t$threads/h$hashMb"

    fun preset(): SpeedPreset? = SpeedPreset.values().firstOrNull { it.depth == depth && it.movetimeMs == movetimeMs && it.multiPv == multiPv }

    fun withPreset(p: SpeedPreset) = copy(depth = p.depth, movetimeMs = p.movetimeMs, multiPv = p.multiPv)
}

object EnginePolicy {
    /** Spec §3.3: threads/hash chosen from device RAM, cores and thermal state. */
    fun recommended(context: Context): EngineSettings {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val gb = mi.totalMem / (1024.0 * 1024 * 1024)
        val hash = when {
            gb >= 8 -> 256
            gb >= 6 -> 128
            gb >= 4 -> 64
            else -> 32
        }
        val cores = Runtime.getRuntime().availableProcessors()
        // Leave two cores for the UI/system; Stockfish scales well across the rest.
        var threads = (cores - 2).coerceIn(1, 6)
        if (isHot(context)) threads = minOf(threads, 2)
        return EngineSettings(depth = 0, multiPv = 0, threads = threads, hashMb = hash, recheck = false).withPreset(SpeedPreset.BALANCED)
    }

    fun thermalStatus(context: Context): Int {
        if (Build.VERSION.SDK_INT < 29) return 0
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.currentThermalStatus
    }

    fun isHot(context: Context) = thermalStatus(context) >= PowerManager.THERMAL_STATUS_MODERATE
    fun isCritical(context: Context) = thermalStatus(context) >= PowerManager.THERMAL_STATUS_SEVERE
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("chesslab_settings", Context.MODE_PRIVATE)
    private val defaults = EnginePolicy.recommended(context)
    private val _engine = MutableStateFlow(load())
    val engine: StateFlow<EngineSettings> = _engine

    /** Settings from before time-capped search (no "movetimeMs" key) are replaced by the new defaults. */
    private fun load(): EngineSettings {
        if (!prefs.contains("movetimeMs")) return defaults
        return EngineSettings(
            depth = prefs.getInt("depth", defaults.depth),
            multiPv = prefs.getInt("multiPv", defaults.multiPv),
            threads = prefs.getInt("threads", defaults.threads),
            hashMb = prefs.getInt("hashMb", defaults.hashMb),
            recheck = prefs.getBoolean("recheck", defaults.recheck),
            recheckExtraDepth = prefs.getInt("recheckExtra", defaults.recheckExtraDepth),
            movetimeMs = prefs.getLong("movetimeMs", defaults.movetimeMs),
        )
    }

    fun update(s: EngineSettings) {
        prefs.edit()
            .putInt("depth", s.depth).putInt("multiPv", s.multiPv).putInt("threads", s.threads)
            .putInt("hashMb", s.hashMb).putBoolean("recheck", s.recheck).putInt("recheckExtra", s.recheckExtraDepth)
            .putLong("movetimeMs", s.movetimeMs)
            .apply()
        _engine.value = s
    }

    fun resetToRecommended() = update(defaults)
}
