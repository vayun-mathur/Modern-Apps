package com.vayunmathur.library.rageshake

import com.vayunmathur.library.log.CrashCapture
import com.vayunmathur.library.log.LogBuffer

import android.content.Context
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds the `rageshake.zip` report. This module is consumed only by the
 * shared activity shell in `:library:ui`; app modules never depend on it
 * and never name its types.
 *
 * The report is a file, never a network call: apps without the INTERNET
 * permission (and apps that have it — the flow is identical everywhere by
 * design) save the zip through the system document picker, and the user
 * uploads it themselves at `https://git.maproj.org/rageshake`. No report
 * data leaves the device until the user does that.
 *
 * Zip layout:
 *  - `manifest.json` — app package/name/version, device model + Android
 *    version, report time, and the user's description.
 *  - `description.txt` — the user's description on its own, so a report can
 *    be skimmed without parsing JSON.
 *  - `logs.txt` — the [LogBuffer] ring (recent [Log] lines, oldest first).
 *  - `crashes/last_crash*.txt` — the persisted crash reports from
 *    [CrashCapture], when any exist.
 */
object RageShake {
    /** Where the user uploads a saved report. Shown in the report dialog. */
    const val UPLOAD_URL = "https://git.maproj.org/rageshake"

    /** Directory under `cacheDir` holding generated report zips. */
    const val REPORT_DIR_NAME = "rageshake"

    /** Suggested document name for a report built at [nowMillis]. */
    fun suggestedFileName(nowMillis: Long = System.currentTimeMillis()): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(nowMillis))
        return "rageshake-$stamp.zip"
    }

    /**
     * Build a report zip in `cacheDir/rageshake/` and return it, or null when
     * building failed (the caller surfaces a plain error; never throws).
     */
    fun buildReport(
        context: Context,
        description: String,
    ): File? =
        runCatching {
            val dir = File(context.cacheDir, REPORT_DIR_NAME)
            if (!dir.exists()) dir.mkdirs()
            // One pending report is enough: replace any unsent previous build.
            dir.listFiles()?.forEach { if (it.isFile) runCatching { it.delete() } }
            val target = File(dir, suggestedFileName())
            target.outputStream().buffered().use { out ->
                writeReportZip(out, reportContents(context, description))
            }
            target
        }.getOrNull()

    /**
     * Build a report and stream it into [uri] (a document the user picked).
     * Returns false instead of throwing on any failure.
     */
    fun writeReportTo(
        context: Context,
        uri: Uri,
        description: String,
    ): Boolean =
        runCatching {
            val out = context.contentResolver.openOutputStream(uri, "w") ?: return false
            out.buffered().use { writeReportZip(it, reportContents(context, description)) }
            true
        }.getOrDefault(false)

    /** The zip entries for one report, gathered from the live app. */
    internal fun reportContents(
        context: Context,
        description: String,
    ): Map<String, String> {
        val nowMillis = System.currentTimeMillis()
        val entries = LinkedHashMap<String, String>()
        entries["manifest.json"] = renderManifest(manifestFields(context, description, nowMillis))
        entries["description.txt"] = description.trim() + "\n"
        entries["logs.txt"] = LogBuffer.snapshotText()
        val filesDir = context.filesDir
        if (filesDir != null) {
            val crashes = CrashCapture.crashesDir(filesDir)
            crashes
                .listFiles()
                ?.filter { it.isFile && it.name.startsWith("last_crash") && it.extension == "txt" }
                ?.sortedBy { it.name }
                ?.forEach { file ->
                    runCatching { entries["crashes/${file.name}"] = file.readText() }
                }
        }
        return entries
    }

    /** Write [entries] (name → text) as a zip to [out]. Pure; unit-tested. */
    internal fun writeReportZip(
        out: OutputStream,
        entries: Map<String, String>,
    ) {
        ZipOutputStream(out).use { zip ->
            for ((name, text) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

    internal fun manifestFields(
        context: Context,
        description: String,
        nowMillis: Long,
    ): List<Pair<String, String>> {
        var appName = context.packageName
        var appVersion = "unknown"
        runCatching {
            val pm = context.packageManager
            val info = pm.getPackageInfo(context.packageName, 0)

            @Suppress("DEPRECATION")
            val code =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
            appVersion = "${info.versionName ?: "unknown"} ($code)"
            runCatching {
                pm.getApplicationLabel(pm.getApplicationInfo(context.packageName, 0)).toString()
            }.onSuccess { appName = it }
        }
        val timestamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date(nowMillis))
        return listOf(
            "format" to "1",
            "created" to timestamp,
            "appPackage" to context.packageName,
            "appName" to appName,
            "appVersion" to appVersion,
            "deviceManufacturer" to (Build.MANUFACTURER ?: "unknown"),
            "deviceModel" to (Build.MODEL ?: "unknown"),
            "androidRelease" to (Build.VERSION.RELEASE ?: "unknown"),
            "androidSdk" to Build.VERSION.SDK_INT.toString(),
            "description" to description.trim(),
            "upload" to UPLOAD_URL,
        )
    }

    /** Render manifest fields as a flat JSON object. Pure; unit-tested. */
    internal fun renderManifest(fields: List<Pair<String, String>>): String =
        buildString {
            append("{\n")
            fields.forEachIndexed { index, (key, value) ->
                append("  \"")
                    .append(escapeJson(key))
                    .append("\": \"")
                    .append(escapeJson(value))
                    .append('"')
                append(if (index == fields.lastIndex) "\n" else ",\n")
            }
            append("}\n")
        }

    internal fun escapeJson(value: String): String =
        buildString(value.length) {
            for (c in value) {
                when (c) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (c < ' ') append(String.format(Locale.US, "\\u%04x", c.code)) else append(c)
                }
            }
        }
}
