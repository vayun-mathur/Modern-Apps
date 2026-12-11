package com.vayunmathur.code.platform

import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

private const val TERMINAL_TAG = "TerminalSession"

/**
 * A line-based shell scoped to a project directory.
 *
 * Runs `/system/bin/sh -l` with its working directory set to the opened project and stderr folded
 * into stdout, streaming output back a line at a time via [onLine] (delivered on the main thread).
 * This is intentionally **not** a full PTY: ANSI colours and full-screen TUIs (vi/less) are out of
 * scope, and on modern Android only the system toybox/`sh` is reachable — non-system binaries are
 * blocked by W^X, and only the granted external-storage tree is accessible.
 *
 * Construction starts the OS process and must therefore run off the main thread.
 */
class TerminalSession(
    dir: File,
    private val onLine: (String) -> Unit,
    private val onExit: () -> Unit,
    private val onError: (IOException) -> Unit = {},
) {
    private val process: Process =
        ProcessBuilder(listOf("/system/bin/sh", "-l"))
            .directory(dir)
            .redirectErrorStream(true)
            .start()

    private val writerLock = Any()
    private val writer = process.outputStream.bufferedWriter()
    private val closing = AtomicBoolean(false)
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    init {
        scope.launch {
            try {
                process.inputStream.bufferedReader().use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        withContext(Dispatchers.Main) { onLine(line) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (!closing.get()) {
                    Log.error(TERMINAL_TAG, "Terminal output stream closed unexpectedly", e)
                }
            }
            withContext(Dispatchers.Main) { onExit() }
        }
    }

    /** Writes [command] followed by a newline to the shell's stdin. */
    fun send(command: String) {
        scope.launch {
            val writeError =
                synchronized(writerLock) {
                    try {
                        writer.write(command)
                        writer.newLine()
                        writer.flush()
                        null
                    } catch (e: IOException) {
                        Log.error(TERMINAL_TAG, "Failed writing command to terminal stdin", e)
                        e
                    }
                }
            if (writeError != null && !closing.get()) {
                withContext(Dispatchers.Main) { onError(writeError) }
            }
        }
    }

    /** Kills the shell and stops the reader. */
    fun close() {
        closing.set(true)
        scope.cancel()
        synchronized(writerLock) {
            try {
                writer.close()
            } catch (e: IOException) {
                Log.status(TERMINAL_TAG, "Ignoring stdin close error during shutdown", e)
            }
        }
        try {
            process.inputStream.close()
        } catch (e: IOException) {
            Log.status(TERMINAL_TAG, "Ignoring stdout close error during shutdown", e)
        }
        process.destroy()
        if (process.isAlive) process.destroyForcibly()
    }
}
