package com.vayunmathur.library.wearlink.rageshake

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.vayunmathur.library.log.BreadcrumbBuffer
import com.vayunmathur.library.log.CrashCapture
import com.vayunmathur.library.log.LogBuffer
import com.vayunmathur.library.log.RageshakeContributors
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Watch -> phone WearLink conduit relay for Wear OS bug reports.
 * Kept self-contained inside `:library:wearlink` (depends only on `:library:log`)
 * so `:library:wearlink` takes no dependency on `:library:rageshake`.
 */
object WearRageshakeProtocol {
    const val APP_ID = "rageshake"
    const val REPORT_PATH = "/rageshake/report"
    const val MAX_REPORT_BYTES = 256 * 1024
    private const val REPORT_DIR_NAME = "rageshake"
    private const val WATCH_LATEST_FILE = "watch_latest.zip"
    private const val MAX_LOG_CHARS = 96 * 1024

    /** Build a compact zipped watch diagnostic report (capped to [MAX_REPORT_BYTES]). */
    fun buildWatchReportZip(
        context: Context,
        nowMillis: Long = System.currentTimeMillis(),
    ): ByteArray {
        val entries = LinkedHashMap<String, String>()
        val stamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date(nowMillis))
        var appVersion = "unknown"
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            @Suppress("DEPRECATION")
            val code =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
            appVersion = "${info.versionName ?: "unknown"} ($code)"
        }
        entries["manifest.json"] =
            buildString {
                append("{\n")
                append("  \"format\": \"2\",\n")
                append("  \"created\": \"").append(escape(stamp)).append("\",\n")
                append("  \"appPackage\": \"").append(escape(context.packageName)).append("\",\n")
                append("  \"appVersion\": \"").append(escape(appVersion)).append("\",\n")
                append("  \"formFactor\": \"watch\",\n")
                append("  \"deviceManufacturer\": \"").append(escape(Build.MANUFACTURER ?: "unknown")).append("\",\n")
                append("  \"deviceModel\": \"").append(escape(Build.MODEL ?: "unknown")).append("\",\n")
                append("  \"androidRelease\": \"").append(escape(Build.VERSION.RELEASE ?: "unknown")).append("\",\n")
                append("  \"androidSdk\": \"").append(Build.VERSION.SDK_INT).append("\",\n")
                append("  \"uptimeMs\": \"").append(RageshakeContributors.uptimeMs(nowMillis)).append("\"\n")
                append("}\n")
            }

        val crumbs = BreadcrumbBuffer.snapshotText()
        if (crumbs.isNotEmpty()) entries["breadcrumbs.txt"] = crumbs

        val logs = LogBuffer.snapshotText()
        entries["logs.txt"] = if (logs.length > MAX_LOG_CHARS) logs.substring(logs.length - MAX_LOG_CHARS) else logs

        val filesDir = context.filesDir
        if (filesDir != null) {
            val prev = LogBuffer.readPreviousSessionText(filesDir)
            if (prev.isNotEmpty()) entries["logs_prev.txt"] = prev
            val crashes = CrashCapture.crashesDir(filesDir)
            crashes
                .listFiles()
                ?.filter { it.isFile && it.name.startsWith("last_crash") && it.extension == "txt" }
                ?.sortedBy { it.name }
                ?.forEach { file ->
                    runCatching { entries["crashes/${file.name}"] = file.readText() }
                }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val am = context.getSystemService(ActivityManager::class.java)
                val reasons = am?.getHistoricalProcessExitReasons(null, 0, 5).orEmpty()
                if (reasons.isNotEmpty()) {
                    entries["exit_reasons.txt"] =
                        reasons.joinToString("\n") { info ->
                            "ts=${info.timestamp} pid=${info.pid} reason=${info.reason} status=${info.status} desc=${info.description ?: ""}"
                        } + "\n"
                }
            }
        }

        for ((name, text) in RageshakeContributors.collectAll()) {
            entries["extras/$name.txt"] = text
        }

        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            for ((name, text) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    /**
     * Save a watch report received on the phone under `filesDir/rageshake/watch_latest.zip`
     * so phone rageshakes automatically embed it as `watch_rageshake.zip`.
     */
    fun saveReceivedWatchReport(
        context: Context,
        bytes: ByteArray,
    ): File? {
        if (bytes.isEmpty() || bytes.size > MAX_REPORT_BYTES) return null
        return runCatching {
            val dir = File(context.filesDir, REPORT_DIR_NAME)
            if (!dir.exists()) dir.mkdirs()
            val tmp = File(dir, "$WATCH_LATEST_FILE.tmp")
            val target = File(dir, WATCH_LATEST_FILE)
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                target.writeBytes(bytes)
                tmp.delete()
            }
            target
        }.getOrNull()
    }

    private fun escape(s: String): String =
        s
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
}
