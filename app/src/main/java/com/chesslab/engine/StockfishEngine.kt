package com.chesslab.engine

import android.content.Context
import android.net.Uri
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedReader
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/** Imports the Android ARM64 Stockfish executable from a .tar or .tar.gz archive, skipping source files. */
class StockfishEngine(private val context: Context) {
    private val engineDir = File(context.filesDir, "stockfish").apply { mkdirs() }
    private val binary = File(engineDir, "stockfish")

    fun importArchive(uri: Uri): String {
        var found = false
        context.contentResolver.openInputStream(uri).use { raw ->
            requireNotNull(raw) { "Could not open the selected archive." }
            val buffered = BufferedInputStream(raw)
            buffered.mark(2)
            val b1 = buffered.read()
            val b2 = buffered.read()
            buffered.reset()
            val archiveStream = if (b1 == 0x1f && b2 == 0x8b) GzipCompressorInputStream(buffered) else buffered
            TarArchiveInputStream(archiveStream).use { tar ->
                var entry = tar.nextTarEntry
                while (entry != null) {
                    val name = entry.name.replace('\\', '/')
                    val baseName = name.substringAfterLast('/')
                    val isLikelyEngine = baseName == "stockfish" ||
                        baseName == "stockfish-android-arm64-universal" ||
                        baseName.startsWith("stockfish-android-arm64-universal-")
                    if (!entry.isDirectory && isLikelyEngine) {
                        binary.outputStream().use { out ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val count = tar.read(buffer)
                                if (count < 0) break
                                out.write(buffer, 0, count)
                            }
                        }
                        found = true
                        break
                    }
                    entry = tar.nextTarEntry
                }
            }
        }
        check(found && binary.length() > 1_000_000L) { "Stockfish executable was not found in this archive." }
        check(binary.setExecutable(true, true) || binary.canExecute()) { "Android could not mark Stockfish executable." }
        binary.inputStream().use { input ->
            val h = ByteArray(20)
            check(input.read(h) == h.size && h[0] == 0x7f.toByte() && h[1] == 0x45.toByte() &&
                h[2] == 0x4c.toByte() && h[3] == 0x46.toByte() && h[4] == 2.toByte() &&
                h[18] == 0xb7.toByte() && h[19] == 0x00.toByte()) {
                "The selected file is not a 64-bit ARM (AArch64) executable."
            }
        }
        return "Stockfish imported (" + (binary.length() / (1024 * 1024)) + " MB). Run the engine test on this phone."
    }

    fun isInstalled(): Boolean = binary.exists() && binary.length() > 1_000_000L && binary.canExecute()

    /** Runs bounded UCI analysis and returns MultiPV info lines plus bestmove. */
    fun analyze(fen: String, depth: Int = 14, multiPv: Int = 3): String {
        check(isInstalled()) { "Import the Stockfish Android ARM64 archive first." }
        require(depth in 1..30) { "Depth must be between 1 and 30." }
        val process = ProcessBuilder(binary.absolutePath).directory(engineDir).redirectErrorStream(true).start()
        try {
            val writer = process.outputStream.bufferedWriter()
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            writer.write("uci\n"); writer.flush()
            val handshake = readUntil(reader, "uciok", 30)
            writer.write("setoption name Threads value 2\n")
            writer.write("setoption name Hash value 128\n")
            writer.write("setoption name MultiPV value $multiPv\n")
            writer.write("isready\n"); writer.flush()
            readUntil(reader, "readyok", 30)
            writer.write("position fen $fen\n")
            writer.write("go depth $depth\n"); writer.flush()
            val output = StringBuilder(handshake)
            val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3)
            while (System.nanoTime() < deadline) {
                val line = reader.readLine() ?: break
                output.append(line).append('\n')
                if (line.startsWith("bestmove")) return output.toString()
            }
            error("Stockfish analysis timed out before returning bestmove.")
        } finally {
            try { process.outputStream.bufferedWriter().apply { write("quit\n"); flush() } } catch (_: Exception) {}
            process.destroy()
            if (process.isAlive) process.destroyForcibly()
        }
    }

    private fun readUntil(reader: BufferedReader, marker: String, seconds: Long): String {
        val result = StringBuilder()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
        while (System.nanoTime() < deadline) {
            if (!reader.ready()) { Thread.sleep(20); continue }
            val line = reader.readLine() ?: break
            result.append(line).append('\n')
            if (line.trim() == marker) return result.toString()
        }
        error("Stockfish did not respond with $marker. The binary may not execute on this Android device.")
    }
}
