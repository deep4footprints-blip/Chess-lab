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

data class EngineSettings(
    val depth: Int,
    val multiPv: Int,
    val threads: Int,
    val hashMb: Int,
    val recheck: Boolean,
    val recheckExtraDepth: Int = 4,
) {
    /** Identifies search budget + options; positions are only compared when this is equal. */
    fun budgetKey(depthOverride: Int? = null) = "d${depthOverride ?: depth}/mpv$multiPv/t$threads/h$hashMb"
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
        var threads = (cores / 2).coerceIn(1, 4)
        if (isHot(context)) threads = 1
        return EngineSettings(depth = 16, multiPv = 3, threads = threads, hashMb = hash, recheck = true)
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

    private fun load() = EngineSettings(
        depth = prefs.getInt("depth", defaults.depth),
        multiPv = prefs.getInt("multiPv", defaults.multiPv),
        threads = prefs.getInt("threads", defaults.threads),
        hashMb = prefs.getInt("hashMb", defaults.hashMb),
        recheck = prefs.getBoolean("recheck", defaults.recheck),
        recheckExtraDepth = prefs.getInt("recheckExtra", defaults.recheckExtraDepth),
    )

    fun update(s: EngineSettings) {
        prefs.edit()
            .putInt("depth", s.depth).putInt("multiPv", s.multiPv).putInt("threads", s.threads)
            .putInt("hashMb", s.hashMb).putBoolean("recheck", s.recheck).putInt("recheckExtra", s.recheckExtraDepth)
            .apply()
        _engine.value = s
    }

    fun resetToRecommended() = update(defaults)
}
