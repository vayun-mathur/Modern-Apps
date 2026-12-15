package com.vayunmathur.library.log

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

    /** The retained lines joined for a text file, oldest first. */
    fun snapshotText(): String = synchronized(entries) { entries.joinToString(separator = "") }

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
