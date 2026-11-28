package app.chesslab.engine

import app.chesslab.domain.Candidate
import app.chesslab.domain.Color
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/** Actionable engine failure; [code] is stable for UI/tests, [message] is shown to the user. */
open class EngineException(val code: String, message: String, cause: Throwable? = null) : Exception(message, cause)
class EngineTimeoutException(message: String) : EngineException("TIMEOUT", message)

data class SearchLimit(val depth: Int? = null, val nodes: Long? = null, val movetimeMs: Long? = null) {
    fun goArgs(): String = buildString {
        depth?.let { append("depth $it ") }
        nodes?.let { append("nodes $it ") }
        movetimeMs?.let { append("movetime $it ") }
        if (isEmpty()) append("depth 12 ")
    }.trim()
}

data class SearchResult(
    val candidates: List<Candidate>,
    val bestMove: String?,
    val depth: Int,
    val nodes: Long,
    val timeMs: Long,
) {
    val nps: Long get() = if (timeMs > 0) nodes * 1000 / timeMs else 0
}

data class EngineIdentity(val name: String, val version: String, val options: Map<String, UciOption>) {
    val supportsWdl: Boolean get() = options.containsKey("UCI_ShowWDL")
}

/** One running UCI engine process. Not thread-safe: callers serialise access (see EngineManager). */
class UciEngine private constructor(private val process: Process) : Closeable {
    private val lines = Channel<String>(Channel.UNLIMITED)
    private val writer = BufferedWriter(OutputStreamWriter(process.outputStream))
    private var currentMultiPv = 1
    lateinit var identity: EngineIdentity
        private set

    init {
        Thread {
            try {
                BufferedReader(InputStreamReader(process.inputStream)).use { r ->
                    while (true) {
                        val l = r.readLine() ?: break
                        lines.trySend(l)
                    }
                }
            } catch (_: IOException) {
            } finally {
                lines.close()
            }
        }.apply { isDaemon = true; name = "uci-reader"; start() }
    }

    fun send(cmd: String) {
        try {
            writer.write(cmd)
            writer.write("\n")
            writer.flush()
        } catch (e: IOException) {
            throw EngineException("PIPE", "Engine process is not accepting commands (it probably crashed).", e)
        }
    }

    private suspend fun awaitLine(timeoutMs: Long): String {
        val r = withTimeoutOrNull(timeoutMs) { lines.receiveCatching() }
            ?: throw EngineTimeoutException("Engine did not respond within ${timeoutMs / 1000}s.")
        return r.getOrNull() ?: throw EngineException("EXITED", "Engine process exited unexpectedly.")
    }

    /** Reads until [done] returns true for a line; every line is passed to [onLine] first. */
    private suspend fun readUntil(timeoutMs: Long, onLine: (String) -> Unit = {}, done: (String) -> Boolean) {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            val remaining = (end - System.nanoTime()) / 1_000_000
            if (remaining <= 0) throw EngineTimeoutException("Engine did not respond within ${timeoutMs / 1000}s.")
            val line = awaitLine(remaining)
            onLine(line)
            if (done(line)) return
        }
    }

    /** `uci` -> `uciok`, `isready` -> `readyok` (spec §3.3). */
    private suspend fun handshake() {
        send("uci")
        var name: String? = null
        val options = LinkedHashMap<String, UciOption>()
        readUntil(15_000, onLine = { l ->
            UciParser.parseIdName(l)?.let { name = it }
            UciParser.parseOption(l)?.let { options[it.name] = it }
        }) { it.trim() == "uciok" }
        val full = name ?: throw EngineException("NO_ID", "Engine did not identify itself during the UCI handshake.")
        identity = EngineIdentity(full, full.removePrefix("Stockfish").trim(), options)
        isReady()
    }

    suspend fun isReady() {
        send("isready")
        readUntil(30_000) { it.trim() == "readyok" }
    }

    /** Sets only options the engine advertises (never assumes an option exists, spec §8.2). */
    suspend fun setOption(name: String, value: String): Boolean {
        if (!identity.options.containsKey(name)) return false
        send("setoption name $name value $value")
        return true
    }

    suspend fun newGame() {
        send("ucinewgame")
        isReady()
    }

    suspend fun analyze(fen: String, side: Color, limit: SearchLimit, multiPv: Int, timeoutMs: Long = 180_000): SearchResult {
        if (multiPv != currentMultiPv) {
            if (setOption("MultiPV", multiPv.toString())) currentMultiPv = multiPv
            isReady()
        }
        send("position fen $fen")
        send("go ${limit.goArgs()}")
        val collector = MultiPvCollector(side)
        var best: UciBestMove? = null
        try {
            readUntil(timeoutMs, onLine = { l ->
                val info = UciParser.parseInfo(l)
                if (info != null) collector.accept(info) else UciParser.parseBestMove(l)?.let { best = it }
            }) { best != null }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { stopAndDrain() }
            throw e
        } catch (e: EngineTimeoutException) {
            stopAndDrain()
            throw e
        }
        val cands = collector.candidates()
        if (cands.isEmpty()) throw EngineException("NO_LINES", "Engine returned no analysis for this position.")
        return SearchResult(cands, best?.move, collector.maxDepth, collector.lastNodes, collector.lastTimeMs)
    }

    private suspend fun stopAndDrain() {
        try {
            send("stop")
            readUntil(3_000) { UciParser.parseBestMove(it) != null }
        } catch (_: Exception) {
            // best effort; the manager discards the process if it is still unresponsive
        }
    }

    val isAlive: Boolean get() = process.isAlive

    override fun close() {
        try { send("quit") } catch (_: Exception) {}
        try { process.destroy() } catch (_: Exception) {}
        if (process.isAlive) try { process.destroyForcibly() } catch (_: Exception) {}
    }

    companion object {
        /** Starts the binary and completes the UCI handshake. */
        suspend fun launch(exe: File): UciEngine = withContext(Dispatchers.IO) {
            val process = try {
                ProcessBuilder(exe.absolutePath).redirectErrorStream(true).start()
            } catch (e: IOException) {
                throw EngineException(
                    "EXEC_DENIED",
                    "Android refused to execute the engine (${e.message}). The engine must be packaged as a native library.",
                    e,
                )
            }
            val engine = UciEngine(process)
            try {
                engine.handshake()
                engine
            } catch (e: Exception) {
                engine.close()
                throw e
            }
        }
    }
}
