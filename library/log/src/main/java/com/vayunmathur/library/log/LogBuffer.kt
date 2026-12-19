package com.vayunmathur.library.log

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Bounded in-memory ring of the lines emitted through [Log], kept so a
 * rageshake report (see [RageShake]) can attach recent app logs without any
 * network permission, log file, or `READ_LOGS` access.
 *
 * Entries are formatted once, at log time (`<time> <level>/<tag>: <message>`
 * plus the throwable stack trace when present), and the ring is capped by
 * both entry count and total characters: a chatty app evicts its oldest
 * lines instead of growing without bound. Only lines that were actually
 * emitted are recorded — in particular `Log.dev` lines enter the ring only
 * when the dev gate is on, so a release rageshake never carries dev-only
 * payload detail that release logcat would not have shown either.
 *
 * All operations are synchronised on the ring; logging is cheap (one string
 * format per line) and the snapshot used by a rageshake is a single copy.
 */
object LogBuffer {
    /** Maximum number of formatted lines retained. */
    const val MAX_ENTRIES = 2_000

    /** Maximum total characters retained across all lines. */
    const val MAX_CHARS = 512 * 1024

    private val entries = ArrayDeque<String>()
    private var retainedChars = 0

    /** Record one emitted log line. Called only from [Log]; never throws. */
    internal fun record(
        level: String,
        tag: String,
        content: String,
        throwable: Throwable?,
    ) {
        runCatching {
            val line = format(level, tag, content, throwable, System.currentTimeMillis())
            synchronized(entries) {
                entries.addLast(line)
                retainedChars += line.length
                while (entries.size > MAX_ENTRIES || retainedChars > MAX_CHARS) {
                    val evicted = entries.pollFirst() ?: break
                    retainedChars -= evicted.length
                }
            }
        }
    }

    /** The retained lines, oldest first. */
    fun snapshot(): List<String> = synchronized(entries) { ArrayList(entries) }

    /** Directory under `filesDir` holding persisted session log snapshots. */
    const val LOGS_DIR_NAME = "logs"
    private const val CURRENT_SESSION_FILE = "current_session.txt"
    private const val PREV_SESSION_FILE = "prev_session.txt"
    private const val MAX_PERSIST_CHARS = 128 * 1024

    /** The retained lines joined for a text file, oldest first. */
    fun snapshotText(): String = synchronized(entries) { entries.joinToString(separator = "") }

    /** Last [maxLines] retained lines joined for a crash/report excerpt. */
    fun tailText(maxLines: Int): String {
        if (maxLines <= 0) return ""
        return synchronized(entries) {
            val all = ArrayList(entries)
            val start = (all.size - maxLines).coerceAtLeast(0)
            all.subList(start, all.size).joinToString(separator = "")
        }
    }

    /**
     * Promote the prior session's persisted log snapshot to `prev_session.txt`
     * on cold start so a rageshake after a crash or restart still has logs
     * from before the restart. Never throws.
     */
    fun rotateSessionLogs(filesDir: File) {
        runCatching {
            val dir = File(filesDir, LOGS_DIR_NAME)
            val current = File(dir, CURRENT_SESSION_FILE)
            if (current.isFile && current.length() > 0L) {
                val prev = File(dir, PREV_SESSION_FILE)
                if (prev.exists()) prev.delete()
                current.renameTo(prev)
            }
        }
    }

    /**
     * Flush the tail of the in-memory ring to `filesDir/logs/current_session.txt`
     * atomically (called on crash and on activity stop). Never throws.
     */
    fun persistSnapshot(filesDir: File) {
        runCatching {
            val text = snapshotText()
            if (text.isEmpty()) return
            val dir = File(filesDir, LOGS_DIR_NAME)
            if (!dir.exists()) dir.mkdirs()
            val bounded =
                if (text.length > MAX_PERSIST_CHARS) {
                    text.substring(text.length - MAX_PERSIST_CHARS)
                } else {
                    text
                }
            val tmp = File(dir, "$CURRENT_SESSION_FILE.tmp")
            val target = File(dir, CURRENT_SESSION_FILE)
            tmp.writeText(bounded, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(bounded, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    /** Read the prior session's persisted log snapshot, or empty string if absent. */
    fun readPreviousSessionText(filesDir: File): String =
        runCatching {
            val prev = File(File(filesDir, LOGS_DIR_NAME), PREV_SESSION_FILE)
            if (!prev.isFile) return ""
            val text = prev.readText(Charsets.UTF_8)
            if (text.length > MAX_PERSIST_CHARS) text.substring(text.length - MAX_PERSIST_CHARS) else text
        }.getOrDefault("")

    /** Test seam: drop every retained line. */
    internal fun clearForTest() {
        synchronized(entries) {
            entries.clear()
            retainedChars = 0
        }
    }

    internal fun format(
        level: String,
        tag: String,
        content: String,
        throwable: Throwable?,
        nowMillis: Long,
    ): String {
        val timestamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date(nowMillis))
        return buildString {
            append(
                timestamp,
            ).append(' ').append(level).append('/').append(tag).append(": ").append(content).append('\n')
            if (throwable != null) {
                val writer = StringWriter()
                throwable.printStackTrace(PrintWriter(writer))
                append(writer.toString())
                if (!endsWith('\n')) append('\n')
            }
        }
    }
}
