package com.vayunmathur.library.rageshake

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.vayunmathur.library.log.BreadcrumbBuffer
import com.vayunmathur.library.log.CrashCapture
import com.vayunmathur.library.log.LogBuffer
import com.vayunmathur.library.log.RageshakeContributors
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Options controlling one Rageshake v2 report build. */
data class RageShakeOptions(
    val description: String = "",
    val category: RageShakeCategory = RageShakeCategory.OTHER,
    val screenshotPng: ByteArray? = null,
    val includeScreenshot: Boolean = true,
    val attachments: List<RageShakeAttachment> = emptyList(),
    val activity: Activity? = null,
    val encryptReport: Boolean = true,
)

/**
 * Builds the `rageshake-<timestamp>.zip` report (format `"2"`).
 * Consumed only by the shared activity shell in `:library:ui`; app modules
 * never depend on `:library:rageshake` or name its types.
 */
object RageShake {
    /** Where the user uploads a saved report. */
    const val UPLOAD_URL = "https://git.maproj.org/rageshake"

    /** Short display host/path for the sheet's upload link. */
    const val UPLOAD_DISPLAY = "git.maproj.org/rageshake"

    /** Directory under `cacheDir` holding generated report zips. */
    const val REPORT_DIR_NAME = "rageshake"

    /** Optional watch report cached by the phone Watch conduit under `filesDir/rageshake/`. */
    const val WATCH_REPORT_FILE = "watch_latest.zip"
    private const val WATCH_REPORT_MAX_AGE_MS = 30L * 60L * 1000L
    private const val SECCOMP_TRAP_FILE_NAME = "seccomp_last_trap.txt"
    private const val MAX_SECCOMP_TRAP_CHARS = 1024
    private const val ENCRYPTED_README =
        "This Rageshake report is encrypted using FIPS 203 ML-KEM-768 and AES-256-GCM.\n" +
            "Only the developer holding the matching private key can decrypt payload.enc.\n"

    /** Suggested document name for a report built at [nowMillis]. */
    fun suggestedFileName(nowMillis: Long = System.currentTimeMillis()): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(nowMillis))
        return "rageshake-$stamp.zip"
    }

    /** Build a report zip in `cacheDir/rageshake/` and return it, or null on failure. */
    fun buildReport(
        context: Context,
        description: String,
    ): File? = buildReport(context, RageShakeOptions(description = description))

    /** Build a report zip in `cacheDir/rageshake/` from [options], or null on failure. */
    fun buildReport(
        context: Context,
        options: RageShakeOptions,
    ): File? =
        runCatching {
            val dir = File(context.cacheDir, REPORT_DIR_NAME)
            if (!dir.exists()) dir.mkdirs()
            dir.listFiles()?.forEach { if (it.isFile) runCatching { it.delete() } }
            val target = File(dir, suggestedFileName())
            val entries = reportByteEntries(context, options)
            target.outputStream().buffered().use { out ->
                writeReportZipBytes(out, entries)
            }
            target
        }.getOrNull()

    /** Build a shareable `content://` URI via [RageshakeFileProvider] for `ACTION_SEND`. */
    fun buildShareableUri(
        context: Context,
        options: RageShakeOptions,
    ): Uri? =
        runCatching {
            val file = buildReport(context, options) ?: return null
            FileProvider.getUriForFile(context, "${context.packageName}.rageshake.fileprovider", file)
        }.getOrNull()

    /** Stream a report into a SAF document [uri]. Returns false on any failure. */
    fun writeReportTo(
        context: Context,
        uri: Uri,
        description: String,
    ): Boolean = writeReportTo(context, uri, RageShakeOptions(description = description))

    /** Stream a report built from [options] into a SAF document [uri]. */
    fun writeReportTo(
        context: Context,
        uri: Uri,
        options: RageShakeOptions,
    ): Boolean =
        runCatching {
            val out = context.contentResolver.openOutputStream(uri, "w") ?: return false
            val entries = reportByteEntries(context, options)
            out.buffered().use { writeReportZipBytes(it, entries) }
            true
        }.getOrDefault(false)

    /** Format a byte count cleanly for UI labels (e.g. `"48 KB"` or `"1.2 MB"`). */
    fun formatBytes(bytes: Int): String =
        when {
            bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
            bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
            else -> "$bytes B"
        }

    /** Assemble all v2 zip entries (text + binary) from the live app. */
    internal fun reportByteEntries(
        context: Context,
        options: RageShakeOptions,
        nowMillis: Long = System.currentTimeMillis(),
        recipientPubDer: ByteArray? = null,
    ): Map<String, ByteArray> {
        val entries = LinkedHashMap<String, ByteArray>()
        val attachScreenshot =
            options.includeScreenshot && options.screenshotPng != null && options.screenshotPng.isNotEmpty()
        val exitReasons = RageShakeCollectors.collectExitReasons(context)

        val filesDir = context.filesDir
        val crashEntries = if (filesDir != null) collectCrashFiles(filesDir) else emptyMap()
        val hasCrashes = crashEntries.isNotEmpty() || exitReasons.hasCrashOrAnr
        val hasAnr = exitReasons.hasAnr

        entries["manifest.json"] =
            renderManifest(
                manifestFields(
                    context = context,
                    description = options.description,
                    nowMillis = nowMillis,
                    category = options.category,
                    includeScreenshot = attachScreenshot,
                    attachmentCount = options.attachments.size,
                    hasCrashes = hasCrashes,
                    hasAnr = hasAnr,
                ),
            ).toByteArray(Charsets.UTF_8)

        val descText =
            buildString {
                append("category: ").append(options.category.wireValue).append('\n')
                append(options.description.trim()).append('\n')
            }
        entries["description.txt"] = descText.toByteArray(Charsets.UTF_8)

        if (attachScreenshot) {
            entries["screenshot.png"] = options.screenshotPng!!
        }

        if (options.attachments.isNotEmpty()) {
            val usedNames = HashSet<String>()
            for (attachment in options.attachments) {
                if (attachment.bytes.isNotEmpty()) {
                    val entryName = RageShakeAttachmentLoader.uniqueZipEntryName(attachment.displayName, usedNames)
                    entries[entryName] = attachment.bytes
                }
            }
        }

        entries["ui_state.json"] =
            RageShakeCollectors.collectUiStateJson(context, options.activity).toByteArray(Charsets.UTF_8)
        entries["system.json"] = RageShakeCollectors.collectSystemJson(context, nowMillis).toByteArray(Charsets.UTF_8)

        val breadcrumbs = BreadcrumbBuffer.snapshotText()
        if (breadcrumbs.isNotEmpty()) {
            entries["breadcrumbs.txt"] = breadcrumbs.toByteArray(Charsets.UTF_8)
        }

        entries["logs.txt"] = LogBuffer.snapshotText().toByteArray(Charsets.UTF_8)

        if (filesDir != null) {
            val prevLogs = LogBuffer.readPreviousSessionText(filesDir)
            if (prevLogs.isNotEmpty()) {
                entries["logs_prev.txt"] = prevLogs.toByteArray(Charsets.UTF_8)
            }
        }

        val logcat = RageShakeCollectors.collectOwnLogcat()
        if (logcat.isNotEmpty()) {
            entries["logcat.txt"] = logcat.toByteArray(Charsets.UTF_8)
        }

        if (exitReasons.text.isNotEmpty()) {
            entries["exit_reasons.txt"] = exitReasons.text.toByteArray(Charsets.UTF_8)
        }

        for ((name, text) in crashEntries) {
            entries[name] = text.toByteArray(Charsets.UTF_8)
        }

        val threads = RageShakeCollectors.collectThreads()
        if (threads.isNotEmpty()) {
            entries["threads.txt"] = threads.toByteArray(Charsets.UTF_8)
        }

        for ((name, text) in RageshakeContributors.collectAll()) {
            entries["extras/$name.txt"] = text.toByteArray(Charsets.UTF_8)
        }

        if (filesDir != null) {
            val watchZip = File(File(filesDir, REPORT_DIR_NAME), WATCH_REPORT_FILE)
            if (watchZip.isFile && nowMillis - watchZip.lastModified() <= WATCH_REPORT_MAX_AGE_MS) {
                runCatching { watchZip.readBytes() }
                    .getOrNull()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { entries["watch_rageshake.zip"] = it }
            }
        }

        if (!options.encryptReport) {
            return entries
        }

        val innerZipBytes = ByteArrayOutputStream().also { writeReportZipBytes(it, entries) }.toByteArray()
        val pubDer = recipientPubDer ?: RageshakeEncryption.defaultRecipientPublicKeyDer()
        val recipientKeyId =
            if (recipientPubDer == null) RageshakeEncryption.RECIPIENT_KEY_ID else RageshakeEncryption.keyId(pubDer)
        val encryptedPayload = RageshakeEncryption.encryptPayload(innerZipBytes, pubDer)

        return linkedMapOf(
            "manifest.json" to
                renderManifest(
                    encryptedManifestFields(
                        context = context,
                        nowMillis = nowMillis,
                        category = options.category,
                        hasCrashes = hasCrashes,
                        hasAnr = hasAnr,
                        recipientKeyId = recipientKeyId,
                    ),
                ).toByteArray(Charsets.UTF_8),
            "payload.enc" to encryptedPayload,
            "README.txt" to ENCRYPTED_README.toByteArray(Charsets.UTF_8),
        )
    }

    /** Collect JVM crash files and any native `seccomp_last_trap.txt` under `filesDir/crashes/`. */
    internal fun collectCrashFiles(filesDir: File): Map<String, String> {
        val crashEntries = LinkedHashMap<String, String>()
        val crashes = CrashCapture.crashesDir(filesDir)
        crashes
            .listFiles()
            ?.filter {
                it.isFile &&
                    it.extension == "txt" &&
                    (it.name.startsWith("last_crash") || it.name == SECCOMP_TRAP_FILE_NAME)
            }?.sortedBy { it.name }
            ?.forEach { file ->
                runCatching {
                    val raw = file.readText()
                    val text =
                        if (file.name == SECCOMP_TRAP_FILE_NAME && raw.length > MAX_SECCOMP_TRAP_CHARS) {
                            raw.take(MAX_SECCOMP_TRAP_CHARS)
                        } else {
                            raw
                        }
                    if (text.isNotBlank()) {
                        crashEntries["crashes/${file.name}"] = text
                    }
                }
            }
        return crashEntries
    }

    /** Write UTF-8 text [entries] as a zip to [out]. Pure; unit-tested. */
    internal fun writeReportZip(
        out: OutputStream,
        entries: Map<String, String>,
    ) {
        writeReportZipBytes(out, entries.mapValues { it.value.toByteArray(Charsets.UTF_8) })
    }

    /** Write binary [entries] as a zip to [out]. Pure; unit-tested. */
    internal fun writeReportZipBytes(
        out: OutputStream,
        entries: Map<String, ByteArray>,
    ) {
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    private fun resolveAppIdentity(context: Context): Pair<String, String> {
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
        return appName to appVersion
    }

    /** Minimal non-sensitive routing metadata stored in plaintext outer `manifest.json`. */
    internal fun encryptedManifestFields(
        context: Context,
        nowMillis: Long,
        category: RageShakeCategory = RageShakeCategory.OTHER,
        hasCrashes: Boolean = false,
        hasAnr: Boolean = false,
        recipientKeyId: String = RageshakeEncryption.RECIPIENT_KEY_ID,
    ): List<Pair<String, String>> {
        val (appName, appVersion) = resolveAppIdentity(context)
        val timestamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date(nowMillis))
        return listOf(
            "format" to "2",
            "encrypted" to "true",
            "encryptionScheme" to RageshakeEncryption.SCHEME_NAME,
            "recipientKeyId" to recipientKeyId,
            "created" to timestamp,
            "appPackage" to context.packageName,
            "appName" to appName,
            "appVersion" to appVersion,
            "category" to category.wireValue,
            "formFactor" to RageShakeCollectors.detectFormFactor(context),
            "hasCrashes" to hasCrashes.toString(),
            "hasAnr" to hasAnr.toString(),
            "upload" to UPLOAD_URL,
        )
    }

    internal fun manifestFields(
        context: Context,
        description: String,
        nowMillis: Long,
        category: RageShakeCategory = RageShakeCategory.OTHER,
        includeScreenshot: Boolean = false,
        attachmentCount: Int = 0,
        hasCrashes: Boolean = false,
        hasAnr: Boolean = false,
    ): List<Pair<String, String>> {
        val (appName, appVersion) = resolveAppIdentity(context)
        val timestamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date(nowMillis))
        val isMaos = runCatching { RageshakeContract.resolveSystemService(context) != null }.getOrDefault(false)
        val abis = Build.SUPPORTED_ABIS?.joinToString(",").orEmpty()
        return listOf(
            "format" to "2",
            "created" to timestamp,
            "appPackage" to context.packageName,
            "appName" to appName,
            "appVersion" to appVersion,
            "category" to category.wireValue,
            "formFactor" to RageShakeCollectors.detectFormFactor(context),
            "deviceManufacturer" to (Build.MANUFACTURER ?: "unknown"),
            "deviceModel" to (Build.MODEL ?: "unknown"),
            "androidRelease" to (Build.VERSION.RELEASE ?: "unknown"),
            "androidSdk" to Build.VERSION.SDK_INT.toString(),
            "buildFingerprint" to (Build.FINGERPRINT ?: "unknown"),
            "abis" to abis,
            "isMaos" to isMaos.toString(),
            "uptimeMs" to RageshakeContributors.uptimeMs(nowMillis).toString(),
            "includeScreenshot" to includeScreenshot.toString(),
            "attachmentCount" to attachmentCount.toString(),
            "hasCrashes" to hasCrashes.toString(),
            "hasAnr" to hasAnr.toString(),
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
