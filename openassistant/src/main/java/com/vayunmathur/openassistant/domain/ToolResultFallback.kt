package com.vayunmathur.openassistant.domain

/**
 * Formats an honest user-facing reply directly from executed tool results when
 * the model produces a blank or degenerate follow-up round after running one or
 * more tools.
 *
 * Returning the verified tool outcome directly avoids falling back to a
 * tool-less regeneration that cannot see the executed call and would contradict
 * a write that already succeeded (e.g. claiming it cannot create a note right
 * after `create_note` succeeded).
 */
object ToolResultFallback {
    private const val SUCCESS_PREFIX = "Success:"
    private const val ERROR_PREFIX = "Error:"
    private const val MISSING_APP_MARKER = " app is required but not installed."
    private const val OUTDATED_APP_MARKER = " app is installed but needs an update"
    private val MODEL_GUIDANCE_SUFFIXES =
        listOf(
            " Try to help the user with your own knowledge instead.",
            " Use web_search to answer with current information instead if helpful.",
        )

    /**
     * Builds a clean user-facing fallback message from [executedTools], or null
     * when no tool produced usable text.
     */
    fun format(executedTools: List<ExecutedToolCall>): String? {
        if (executedTools.isEmpty()) return null
        val formatted =
            executedTools
                .mapNotNull { formatOne(it) }
                .distinct()
        if (formatted.isEmpty()) return null
        return formatted.joinToString("\n\n")
    }

    private fun formatOne(call: ExecutedToolCall): String? {
        val raw = call.result.trim()
        if (raw.isEmpty()) return null
        if (raw.equals("UI rendered", ignoreCase = true)) return null
        if (raw.contains(MISSING_APP_MARKER) || raw.contains(OUTDATED_APP_MARKER)) {
            return stripModelGuidance(raw)
        }
        if (raw.startsWith(SUCCESS_PREFIX, ignoreCase = true)) {
            val detail = raw.substring(SUCCESS_PREFIX.length).trim()
            return if (detail.isEmpty()) "Done." else ensureTerminalPunctuation(detail)
        }
        if (raw.startsWith(ERROR_PREFIX, ignoreCase = true)) {
            val detail = raw.substring(ERROR_PREFIX.length).trim()
            val readableTool = call.name.replace('_', ' ')
            return if (detail.isEmpty()) {
                "Could not complete $readableTool."
            } else {
                ensureTerminalPunctuation("Could not complete $readableTool: $detail")
            }
        }
        return raw
    }

    /** Strips internal model-only fallback instructions before showing a tool result to the user. */
    fun stripModelGuidance(text: String): String {
        var cleaned = text.trim()
        for (suffix in MODEL_GUIDANCE_SUFFIXES) {
            if (cleaned.endsWith(suffix)) {
                cleaned = cleaned.removeSuffix(suffix).trimEnd()
            }
        }
        return cleaned
    }

    private fun ensureTerminalPunctuation(text: String): String =
        when (text.lastOrNull()) {
            '.', '!', '?' -> text
            else -> "$text."
        }
}
