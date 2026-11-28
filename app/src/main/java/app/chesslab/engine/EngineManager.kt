package app.chesslab.engine

import android.content.Context
import android.os.Build
import app.chesslab.data.EngineSettings
import app.chesslab.domain.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

data class EngineInfo(
    val name: String,
    val version: String,
    val sha256: String,
    val sizeBytes: Long,
    val deviceAbi: String,
    val elfMachine: String,
    val path: String,
    val supportsWdl: Boolean,
    val optionNames: List<String>,
)

sealed interface EngineStatus {
    data object Unchecked : EngineStatus
    data object Checking : EngineStatus
    data class Ready(val info: EngineInfo) : EngineStatus
    data class Failed(val code: String, val message: String) : EngineStatus
}

data class SelfTestResult(val passed: Boolean, val lines: List<String>)

/**
 * Owns the single engine process. The binary is the Stockfish build packaged as
 * `libstockfish.so`: Android extracts it to the app's native-library directory, which (unlike
 * app-private data) is allowed to execute on current Android versions.
 */
class EngineManager(private val context: Context) {
    private val mutex = Mutex()
    private var engine: UciEngine? = null
    private var appliedKey: String? = null
    private var cachedHash: Pair<String, String>? = null

    private val _status = MutableStateFlow<EngineStatus>(EngineStatus.Unchecked)
    val status: StateFlow<EngineStatus> = _status

    fun executable(): File = File(context.applicationInfo.nativeLibraryDir, "libstockfish.so")

    val info: EngineInfo? get() = (_status.value as? EngineStatus.Ready)?.info

    /** Static checks: present, plausible size, ELF header is AArch64, device supports arm64. */
    private fun preflight(): EngineStatus.Failed? {
        if (!Build.SUPPORTED_ABIS.contains("arm64-v8a")) {
            return EngineStatus.Failed("WRONG_ABI", "This device does not support arm64-v8a (supports ${Build.SUPPORTED_ABIS.joinToString()}), which is the only engine build shipped.")
        }
        val f = executable()
        if (!f.exists()) return EngineStatus.Failed("MISSING", "Engine binary is not installed (${f.name} missing from the native library directory). This build was made without Stockfish.")
        if (f.length() < 1_000_000) return EngineStatus.Failed("CORRUPT", "Engine binary is too small (${f.length()} bytes) to be a real Stockfish build.")
        val machine = try { elfMachine(f) } catch (e: Exception) { return EngineStatus.Failed("CORRUPT", "Cannot read engine binary header: ${e.message}") }
        if (machine != "AArch64") return EngineStatus.Failed("WRONG_ABI", "Engine binary is built for $machine, not AArch64.")
        return null
    }

    private fun elfMachine(f: File): String {
        RandomAccessFile(f, "r").use { r ->
            val h = ByteArray(20)
            r.readFully(h)
            val magic = h[0] == 0x7f.toByte() && h[1] == 'E'.code.toByte() && h[2] == 'L'.code.toByte() && h[3] == 'F'.code.toByte()
            if (!magic) throw IllegalStateException("not an ELF file")
            val machine = (h[18].toInt() and 0xff) or ((h[19].toInt() and 0xff) shl 8)
            return when (machine) {
                183 -> "AArch64"
                40 -> "ARM32"
                62 -> "x86-64"
                3 -> "x86"
                else -> "machine#$machine"
            }
        }
    }

    private suspend fun sha256(f: File): String = withContext(Dispatchers.IO) {
        val key = "${f.length()}:${f.lastModified()}"
        cachedHash?.takeIf { it.first == key }?.second ?: run {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { s ->
                val buf = ByteArray(1 shl 16)
                while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) }
            }
            md.digest().joinToString("") { "%02x".format(it) }.also { cachedHash = key to it }
        }
    }

    /** Full validation including a real UCI handshake. Engine is only "Ready" after this succeeds. */
    suspend fun validate(): EngineStatus {
        _status.value = EngineStatus.Checking
        preflight()?.let { _status.value = it; return it }
        return mutex.withLock {
            try {
                val e = engine?.takeIf { it.isAlive } ?: UciEngine.launch(executable()).also { engine = it; appliedKey = null }
                val f = executable()
                val st = EngineStatus.Ready(
                    EngineInfo(
                        name = e.identity.name, version = e.identity.version, sha256 = sha256(f), sizeBytes = f.length(),
                        deviceAbi = Build.SUPPORTED_ABIS.first(), elfMachine = elfMachine(f), path = f.absolutePath,
                        supportsWdl = e.identity.supportsWdl, optionNames = e.identity.options.keys.toList(),
                    ),
                )
                _status.value = st
                st
            } catch (e: EngineException) {
                discard()
                EngineStatus.Failed(e.code, e.message ?: "Engine failed").also { _status.value = it }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                discard()
                EngineStatus.Failed("UNEXPECTED", "Unexpected engine error: ${e.javaClass.simpleName}: ${e.message}").also { _status.value = it }
            }
        }
    }

    private fun discard() {
        try { engine?.close() } catch (_: Exception) {}
        engine = null
        appliedKey = null
    }

    private suspend fun configured(settings: EngineSettings): UciEngine {
        val e = engine?.takeIf { it.isAlive } ?: UciEngine.launch(executable()).also { engine = it; appliedKey = null }
        val key = "${settings.threads}/${settings.hashMb}"
        if (appliedKey != key) {
            e.setOption("Threads", settings.threads.toString())
            e.setOption("Hash", settings.hashMb.toString())
            e.setOption("UCI_ShowWDL", "true")
            e.isReady()
            appliedKey = key
        }
        return e
    }

    /** JSON of the options actually applied, stored with every analysis run (spec: reproducibility). */
    fun optionsJson(settings: EngineSettings): String = JSONObject()
        .put("Threads", settings.threads).put("Hash", settings.hashMb).put("MultiPV", settings.multiPv)
        .put("UCI_ShowWDL", info?.supportsWdl ?: false).toString()

    /** Waits for the engine; use for batch work. On any engine failure the process is discarded. */
    suspend fun <T> withEngine(settings: EngineSettings, block: suspend (UciEngine) -> T): T = mutex.withLock { runLocked(settings, block) }

    /** Returns null if the engine is busy (e.g. a game analysis is running). */
    suspend fun <T> tryWithEngine(settings: EngineSettings, block: suspend (UciEngine) -> T): T? {
        if (!mutex.tryLock()) return null
        try { return runLocked(settings, block) } finally { mutex.unlock() }
    }

    private suspend fun <T> runLocked(settings: EngineSettings, block: suspend (UciEngine) -> T): T {
        preflight()?.let { _status.value = it; throw EngineException(it.code, it.message) }
        try {
            val e = configured(settings)
            return block(e)
        } catch (e: EngineException) {
            discard()
            if (_status.value is EngineStatus.Ready) _status.value = EngineStatus.Failed(e.code, e.message ?: "Engine failed")
            throw e
        }
    }

    /** Spec §3.3: a self-test position and diagnostic if the engine cannot execute. */
    suspend fun selfTest(settings: EngineSettings): SelfTestResult {
        val log = ArrayList<String>()
        val st = validate()
        if (st is EngineStatus.Failed) return SelfTestResult(false, listOf("FAIL: ${st.message}"))
        val info = (st as EngineStatus.Ready).info
        log += "Engine: ${info.name}"
        log += "Binary: ${info.elfMachine}, ${info.sizeBytes / 1024} KiB, sha256 ${info.sha256.take(16)}…"
        log += "UCI handshake OK; WDL ${if (info.supportsWdl) "supported" else "NOT supported (fallback model will be labelled)"}"
        return try {
            val quick = settings.copy(multiPv = 1)
            // 1) start position must produce a legal first move
            val start = withEngine(quick) { it.analyze("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1", Color.WHITE, SearchLimit(depth = 10), 1, 60_000) }
            log += "Start position: best ${start.bestMove}, depth ${start.depth}, ${start.nps / 1000} knps"
            val legalFirst = setOf("a2a3","a2a4","b2b3","b2b4","c2c3","c2c4","d2d3","d2d4","e2e3","e2e4","f2f3","f2f4","g2g3","g2g4","h2h3","h2h4","b1a3","b1c3","g1f3","g1h3")
            val ok1 = start.bestMove in legalFirst
            // 2) back-rank mate in one: Ra8#
            val mate = withEngine(quick) { it.analyze("6k1/5ppp/8/8/8/8/5PPP/R5K1 w - - 0 1", Color.WHITE, SearchLimit(depth = 8), 1, 60_000) }
            val top = mate.candidates.first()
            log += "Mate-in-1 test: best ${mate.bestMove}, score ${top.whiteScore}"
            val ok2 = mate.bestMove == "a1a8" && top.whiteScore.kind == app.chesslab.domain.ScoreKind.MATE && top.whiteScore.value == 1
            val ok3 = !info.supportsWdl || start.candidates.first().whiteWdl != null
            if (!ok3) log += "WDL is advertised but was not reported in search output"
            val passed = ok1 && ok2 && ok3
            log += if (passed) "PASS" else "FAIL: engine output did not match expected results"
            SelfTestResult(passed, log)
        } catch (e: EngineException) {
            log += "FAIL: ${e.message}"
            SelfTestResult(false, log)
        }
    }

    suspend fun shutdown() = mutex.withLock { discard() }
}
