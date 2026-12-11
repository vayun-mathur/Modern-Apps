package com.vayunmathur.logviewer.domain

/**
 * A logcat severity, and the two textual forms of it the app emits.
 *
 * [label] and [letter] are **wire format, not UI text**: [label] lowercased is the `level:` header
 * line, and [letter] is the ` | E+` suffix in the title and the level dropdown's trigger. They are
 * deliberately not localised, so a report shared from a French phone reads the same as one shared
 * from an English one. The dialog shows a translated name alongside.
 */
enum class LogLevel(
    val priority: Int,
    val label: String,
) {
    Verbose(2, "Verbose"),
    Debug(3, "Debug"),
    Info(4, "Info"),
    Warn(5, "Warn"),
    Error(6, "Error"),
    Assert(7, "Assert"),
    ;

    val letter: Char get() = label[0]

    /**
     * The `*:V` argument passed to `logcat`. The same as [letter] except at [Assert]: priority 7
     * is `ANDROID_LOG_FATAL` natively, whose filter letter is `F`, and `logcat` rejects an
     * unrecognised priority letter outright (it exits non-zero, which the reader maps to an
     * unavailable log) - so `*:A` could never show anything.
     */
    val filterLetter: Char get() =
        when (this) {
            Assert -> 'F'
            else -> letter
        }

    val headerValue: String get() = label.lowercase()

    /** Shared constants and helpers for LogLevel. */
    companion object {
        /** Clamped rather than rejected, matching the behaviour of an out-of-range intent extra. */
        fun ofPriority(priority: Int): LogLevel {
            val clamped = priority.coerceIn(Verbose.priority, Assert.priority)
            return entries.first { it.priority == clamped }
        }
    }
}
