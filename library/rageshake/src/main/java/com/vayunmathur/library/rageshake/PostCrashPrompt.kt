package com.vayunmathur.library.rageshake

import android.content.Context
import com.vayunmathur.library.log.CrashCapture
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Detects an unseen crash (`CrashCapture`) or ANR/native crash
 * (`ApplicationExitInfo`) once per process launch so the UI can show a
 * non-intrusive one-tap "Report" snackbar.
 *
 * Suppresses the prompt when the latest process exit was not a crash/ANR
 * (install/update, force-stop, clean exit, low-memory kill, etc.) unless a
 * newer JVM crash occurred afterward, and never prompts for crashes from
 * before the current APK's `lastUpdateTime`.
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
        val exitSnapshot = RageShakeCollectors.collectExitReasons(context)
        val lastUpdateTime =
            runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            }.getOrDefault(0L)
        return shouldPromptForCrash(
            filesDir = filesDir,
            jvmCrashMillis = jvmCrashTs,
            latestExitMillis = exitSnapshot.latestExitTimestampMillis,
            latestExitWasCrashOrAnr = exitSnapshot.latestExitWasCrashOrAnr,
            lastUpdateTimeMillis = lastUpdateTime,
        )
    }

    internal fun shouldPromptForCrash(
        filesDir: File,
        jvmCrashMillis: Long,
        latestExitMillis: Long,
        latestExitWasCrashOrAnr: Boolean,
        lastUpdateTimeMillis: Long,
    ): Boolean {
        val candidateCrashMillis =
            when {
                latestExitWasCrashOrAnr -> maxOf(jvmCrashMillis, latestExitMillis)
                latestExitMillis > 0L -> {
                    if (jvmCrashMillis > latestExitMillis) {
                        jvmCrashMillis
                    } else {
                        checkAndUpdateWatermark(filesDir, maxOf(jvmCrashMillis, latestExitMillis))
                        return false
                    }
                }
                else -> jvmCrashMillis
            }
        if (candidateCrashMillis <= 0L || candidateCrashMillis < lastUpdateTimeMillis) {
            if (candidateCrashMillis > 0L) {
                checkAndUpdateWatermark(filesDir, candidateCrashMillis)
            }
            return false
        }
        return checkAndUpdateWatermark(filesDir, candidateCrashMillis)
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
