package com.vayunmathur.logviewer.platform

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.UserManager
import com.vayunmathur.library.log.Log
import com.vayunmathur.logviewer.R
import com.vayunmathur.logviewer.domain.LogDocument
import com.vayunmathur.logviewer.domain.LogKind
import com.vayunmathur.logviewer.domain.LogLevel
import java.io.IOException
import java.util.regex.PatternSyntaxException

/**
 * Runs `logcat` and turns its output into a [LogDocument].
 *
 * The log is read by executing the binary rather than through an API because there is no public one
 * that returns the same thing: `--format=descriptive` decoding of event-log tags, the `--dividers`
 * markers and per-buffer selection all live in the tool. READ_LOGS is what makes the exec return
 * anything but this process's own lines.
 *
 * `-d` means dump and exit, so this is a snapshot, not a stream - the same as the app it replaces.
 * Re-reading for new filters is another call to this, in the same window.
 */
internal object LogcatReader {
    private const val TAG = "LogcatReader"
    private const val INITIAL_LINE_CAPACITY = 16_384
    internal const val MAX_FILTER_REGEX_LENGTH = 10_000
    internal const val DEFAULT_MAX_LOGCAT_BYTES = 32 shl 20

    /** Tail cap on buffered logcat text to prevent OOM on huge dumps; overridable in unit tests. */
    internal var maxLogcatBytes: Int = DEFAULT_MAX_LOGCAT_BYTES

    val DEFAULT_BUFFERS: List<String> = listOf("main", "system", "crash", "events", "kernel")

    /** Everything selectable in the buffers dialog: the defaults plus radio. */
    val ALL_BUFFERS: List<String> = DEFAULT_BUFFERS + "radio"

    data class Request(
        val targetPackage: String?,
        val buffers: List<String>,
        val level: LogLevel,
        val filterRegex: String,
    )

    /**
     * Whether [regex] compiles and fits within [MAX_FILTER_REGEX_LENGTH]. Checked before anything
     * is re-read: logcat rejects a bad `--regex` outright, so without this the only feedback for a
     * typo was an empty log (now an Unavailable load). The empty filter is valid - it means no
     * `--regex` at all. Dialects differ at the margins (this compiles with the JVM engine, logcat
     * with the native one); a rare pattern accepted here but rejected there still fails the load
     * via the exit-code check in [executeCommand] rather than faking an empty result.
     */
    fun isValidFilterRegex(regex: String): Boolean {
        if (regex.isEmpty()) return true
        if (regex.length > MAX_FILTER_REGEX_LENGTH) return false
        return try {
            Regex(regex)
            true
        } catch (_: PatternSyntaxException) {
            false
        }
    }

    /**
     * Runs [command] and streams its stdout lines. Injectable for tests; production execs
     * `logcat`. A [Sequence] rather than a [List] so [read] parses lines as they arrive:
     * materialising the whole dump first would hold every line twice (the raw list plus
     * the stripped copy) for a log that is already tens of megabytes.
     */
    internal var executeCommand: (List<String>) -> Sequence<String> = { command ->
        val process = ProcessBuilder(command).start()
        try {
            process.outputStream.close()
        } catch (e: IOException) {
            Log.dev(TAG, "unable to close logcat stdin", e)
        }
        // Drain stderr concurrently in bounded chunks so an undrained pipe cannot wedge stdout
        // and huge stderr output cannot OOM the process.
        Thread(
            {
                try {
                    process.errorStream.use { err ->
                        val sink = ByteArray(4096)
                        while (err.read(sink) >= 0) {
                            // discard stderr bytes without buffering in memory
                        }
                    }
                } catch (e: IOException) {
                    Log.dev(TAG, "logcat stderr drain ended", e)
                }
            },
            "logcat-stderr-drain",
        ).apply { isDaemon = true }.start()
        sequence {
            try {
                process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    yieldAll(lines)
                }
                val returnCode = process.waitFor()
                Log.debug(TAG, "logcat return code: $returnCode")
                // A failed logcat (bad --regex, unknown buffer, ...) writes nothing to stdout and
                // exits non-zero. Surfacing those zero lines would show an empty log that looks
                // like "no entries matched", so fail the load instead and let read() map it to
                // Unavailable like any other exec failure.
                if (returnCode != 0) throw IOException("logcat exited with code $returnCode")
            } finally {
                process.destroyForcibly()
            }
        }
    }

    /**
     * [LogLoadResult.Unavailable] when the log must not or cannot be shown.
     *
     * Only the secondary-user refusal carries a message. The others - an unknown target package, a
     * `logcat` that would not run - are malformed input or a broken device rather than something
     * the user did, and the app being replaced closed its window without comment for both.
     */
    fun read(
        context: Context,
        request: Request,
    ): LogLoadResult {
        val isSystemUser = context.getSystemService(UserManager::class.java)?.isSystemUser == true
        if (request.targetPackage == null && !isSystemUser) {
            // A secondary user must not see other users' logs, and the whole-device log is exactly
            // that. Their own apps' logs are still fine.
            return LogLoadResult.Unavailable(R.string.error_system_log_secondary_user)
        }

        val buffers =
            request.buffers
                .map(String::trim)
                .filter { it in ALL_BUFFERS }
                .distinct()
                .ifEmpty { DEFAULT_BUFFERS }
        val buffersArg = buffers.joinToString(",")
        val command = mutableListOf("logcat", "--buffer=$buffersArg", "-d", "--dividers")

        val format = mutableListOf("UTC", "printable")
        // The uid column is noise once the output is already filtered to one app.
        if (request.targetPackage == null) format += "uid"
        format += "descriptive"
        command += "--format=" + format.joinToString(",")

        if (request.filterRegex.isNotEmpty()) command += "--regex=" + request.filterRegex
        command += "*:${request.level.filterLetter}"

        var targetAppInfo: ApplicationInfo? = null
        if (request.targetPackage != null) {
            targetAppInfo =
                try {
                    context.packageManager.getApplicationInfo(request.targetPackage, 0)
                } catch (e: PackageManager.NameNotFoundException) {
                    Log.dev(TAG, "unknown package ${request.targetPackage}", e)
                    return LogLoadResult.Unavailable()
                }
            command += "--uid=${targetAppInfo.uid}"
        }

        Log.debug(TAG, "command: " + command.joinToString(" "))

        // Parsed as it streams in, bounded to the newest maxLogcatBytes so a huge dump cannot OOM.
        val body = readBoundedLines(command) ?: return LogLoadResult.Unavailable()

        val header = mutableListOf("type: logcat", "osVersion: ${Build.FINGERPRINT}")
        ReportHeaders.addDeviceLines(context, header)
        if (targetAppInfo != null) ReportHeaders.addPackageLines(context, targetAppInfo, header)
        header += "buffers: $buffersArg"
        header += "level: ${request.level.headerValue}"
        if (request.filterRegex.isNotEmpty()) header += "filterRegex: ${request.filterRegex}"

        val normalizedRequest = request.copy(buffers = buffers)
        return LogLoadResult.Loaded(
            LogDocument(
                kind = LogKind.Logcat,
                sourcePackage = request.targetPackage,
                title = buildTitle(context, normalizedRequest),
                headerLines = header,
                bodyLines = body,
            ),
        )
    }

    private fun readBoundedLines(command: List<String>): List<String>? {
        val window = ArrayDeque<String>(INITIAL_LINE_CAPACITY)
        var bufferedBytes = 0L
        val capBytes = maxLogcatBytes.toLong()
        try {
            for (line in executeCommand(command)) {
                if (Thread.currentThread().isInterrupted) {
                    throw InterruptedException("logcat read interrupted")
                }
                val cleaned = stripUtcOffset(line)
                window.addLast(cleaned)
                bufferedBytes += cleaned.length.toLong() + 1L
                while (bufferedBytes > capBytes && window.size > 1) {
                    bufferedBytes -= window.removeFirst().length.toLong() + 1L
                }
            }
        } catch (e: IOException) {
            Log.error(TAG, "logcat failed", e)
            return null
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            Log.error(TAG, "logcat interrupted", e)
            return null
        }
        while (window.isNotEmpty() && window.last().isEmpty()) window.removeLast()
        return ArrayList(window)
    }

    /**
     * The title carries the active filters, because the log itself gives no hint that it is
     * filtered and a truncated log that looks complete is worse than no log.
     */
    private fun buildTitle(
        context: Context,
        request: Request,
    ): String {
        val title =
            StringBuilder(
                if (request.targetPackage != null) {
                    context.getString(
                        R.string.app_log_title,
                        ReportHeaders.loadAppLabel(context, request.targetPackage),
                    )
                } else {
                    context.getString(R.string.system_log_title)
                },
            )
        if (request.buffers != DEFAULT_BUFFERS) {
            val letters = request.buffers.mapNotNull { it.trim().firstOrNull()?.uppercaseChar() }.joinToString("")
            if (letters.isNotEmpty()) title.append(" | ").append(letters)
        }
        if (request.level != LogLevel.Verbose) {
            title.append(" | ").append(request.level.letter).append('+')
        }
        if (request.filterRegex.isNotEmpty()) {
            title.append(" | ").append(request.filterRegex)
        }
        return title.toString()
    }

    /**
     * `--format=UTC` stamps every single line with `+0000`, which is the same on all of them and
     * costs six columns of a screen that is already too narrow.
     */
    private fun stripUtcOffset(line: String): String = line.replaceFirst(" +0000", "")
}
