package com.chesslab.engine

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Runs an Android-compatible LCZero executable in the app's private files directory.
 * The executable must be compiled for Android/arm64-v8a. Desktop binaries will not run.
 */
class Lc0Engine(private val context: Context) {
    private val dir = File(context.filesDir, "lc0").apply { mkdirs() }
    private val binary = File(dir, "lc0")
    private val weights = File(dir, "network.pb")

    fun importExecutable(uri: Uri) {
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Cannot open selected LCZero executable." }.use { it.copyTo(binary.outputStream()) }
        }
        check(binary.setExecutable(true, true) || binary.canExecute()) {
            "Could not mark LCZero executable. Select a valid Android ARM64 binary."
        }
    }

    fun importWeights(uri: Uri) {
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Cannot open selected network file." }.use { it.copyTo(weights.outputStream()) }
        }
    }

    fun isReady(): Boolean = binary.exists() && binary.canExecute() && weights.exists() && weights.length() > 0

    fun analyze(fen: String, depth: Int = 12): String {
        check(isReady()) { "Import an Android ARM64 LCZero binary and a network file first." }
        val process = ProcessBuilder(binary.absolutePath, "--weights=${weights.absolutePath}")
            .directory(dir).redirectErrorStream(true).start()
        try {
            val writer = process.outputStream.bufferedWriter()
            val reader = process.inputStream.bufferedReader()
            writer.write("uci\n"); writer.flush()
            val handshake = readUntil(reader, "uciok", 30)
            writer.write("isready\n"); writer.flush()
            readUntil(reader, "readyok", 30)
            writer.write("position fen $fen\n")
            writer.write("go depth $depth\n")
            writer.flush()
            val output = StringBuilder(handshake)
            val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3)
            while (System.nanoTime() < deadline) {
                val line = reader.readLine() ?: break
                output.append(line).append('\n')
                if (line.startsWith("bestmove")) break
            }
            writer.write("quit\n"); writer.flush()
            return output.toString()
        } finally {
            process.destroy()
            if (process.isAlive) process.destroyForcibly()
        }
    }

    private fun readUntil(reader: java.io.BufferedReader, marker: String, seconds: Long): String {
        val result = StringBuilder()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
        while (System.nanoTime() < deadline) {
            if (!reader.ready()) { Thread.sleep(25); continue }
            val line = reader.readLine() ?: break
            result.append(line).append('\n')
            if (line.trim() == marker) return result.toString()
        }
        error("LCZero did not respond with $marker. Check that this is an Android-compatible engine binary.")
    }
}
