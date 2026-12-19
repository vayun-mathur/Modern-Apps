package com.vayunmathur.library.log

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Bounded in-memory ring of PII-free UI/lifecycle breadcrumbs plus the live
 * route back stack (class names only). Consumed by `:library:rageshake` and
 * `:library:wearlink` when assembling bug reports — no permissions, no disk IO.
 */
object BreadcrumbBuffer {
    const val MAX_ENTRIES = 128
    const val MAX_CHARS = 32 * 1024
    private const val MAX_MESSAGE_CHARS = 240

    private val entries = ArrayDeque<String>()
    private var retainedChars = 0

    @Volatile
    private var routeStack: List<String> = emptyList()

    @Volatile
    private var lastRecordedTopRoute: String? = null

    /** Record one breadcrumb line (`<time> [<category>] <message>`). Never throws. */
    fun record(
        category: String,
        message: String,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        runCatching {
            val cleanCategory = category.trim().ifEmpty { "event" }.take(24)
            val cleanMessage =
                message
                    .replace('\n', ' ')
                    .replace('\r', ' ')
                    .trim()
                    .take(MAX_MESSAGE_CHARS)
            if (cleanMessage.isEmpty()) return
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(nowMillis))
            val line = "$stamp [$cleanCategory] $cleanMessage\n"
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

    /**
     * Publish the current navigation back stack (simple class names only).
     * Emits a `[nav]` breadcrumb whenever the top route changes.
     */
    fun updateRouteStack(routes: List<String>) {
        runCatching {
            val sanitized = routes.map { it.trim().take(64) }.filter { it.isNotEmpty() }
            routeStack = sanitized
            val top = sanitized.lastOrNull()
            if (top != null && top != lastRecordedTopRoute) {
                lastRecordedTopRoute = top
                record("nav", sanitized.joinToString(" -> "))
            }
        }
    }

    /** The most recently published navigation route stack (class names only). */
    fun currentRouteStack(): List<String> = routeStack

    /** Retained breadcrumb lines, oldest first. */
    fun snapshot(): List<String> = synchronized(entries) { ArrayList(entries) }

    /** Retained breadcrumb lines joined as UTF-8 text, oldest first. */
    fun snapshotText(): String = synchronized(entries) { entries.joinToString(separator = "") }

    /** Last [maxLines] breadcrumb lines joined as text. */
    fun tailText(maxLines: Int): String {
        if (maxLines <= 0) return ""
        return synchronized(entries) {
            val all = ArrayList(entries)
            val start = (all.size - maxLines).coerceAtLeast(0)
            all.subList(start, all.size).joinToString(separator = "")
        }
    }

    /** Test seam: drop retained breadcrumbs and route stack. */
    internal fun clearForTest() {
        synchronized(entries) {
            entries.clear()
            retainedChars = 0
        }
        routeStack = emptyList()
        lastRecordedTopRoute = null
    }
}
