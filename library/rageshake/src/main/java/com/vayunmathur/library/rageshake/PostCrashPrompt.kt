package com.vayunmathur.library.rageshake

import android.content.Context
import com.vayunmathur.library.log.CrashCapture
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Detects an unseen crash (`CrashCapture`) or ANR/native crash
 * (`ApplicationExitInfo`) once per process launch so the UI can show a
 * non-intrusive one-tap "Report" snackbar.
 */
internal object PostCrashPrompt {
    private const val MARKER_FILE = "rageshake_last_prompted.txt"
    private val checkedThisProcess = AtomicBoolean(false)

    fun checkUnseenCrash(context: Context): Boolean {
        if (!checkedThisProcess.compareAndSet(false, true)) return false
        val filesDir = context.filesDir ?: return false
        val jvmCrashTs =
            runCatching {
                val f = CrashCapture.lastCrashFile(filesDir)
                if (f.isFile) f.lastModified() else 0L
            }.getOrDefault(0L)
        val exitTs = RageShakeCollectors.collectExitReasons(context).latestCrashOrAnrMillis
        val newest = maxOf(jvmCrashTs, exitTs)
        return checkAndUpdateWatermark(filesDir, newest)
    }

    internal fun checkAndUpdateWatermark(
        filesDir: File,
        newestCrashMillis: Long,
    ): Boolean {
        if (newestCrashMillis <= 0L) return false
        val marker = File(filesDir, MARKER_FILE)
        val lastSeen = runCatching { marker.readText().trim().toLong() }.getOrDefault(0L)
        if (newestCrashMillis <= lastSeen) return false
        runCatching { marker.writeText(newestCrashMillis.toString()) }
        return true
    }

    internal fun resetForTest() {
        checkedThisProcess.set(false)
    }
}
