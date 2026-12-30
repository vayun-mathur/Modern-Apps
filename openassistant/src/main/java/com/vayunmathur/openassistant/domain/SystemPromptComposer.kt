package com.vayunmathur.openassistant.domain

/**
 * Pure composition and legacy-normalization helpers for OpenAssistant's system prompt.
 *
 * The built-in system prompt (core assistant behavior and tool-calling rules) is always preserved
 * verbatim and cannot be overwritten by user settings. Optional user text is appended after it
 * under [ADDITIONAL_SECTION_HEADER].
 */
object SystemPromptComposer {
    const val ADDITIONAL_SECTION_HEADER = "Additional user instructions:"

    /**
     * Normalizes a persisted prompt preference into optional additional instructions.
     *
     * Older builds stored the full [builtInPrompt] under `system_prompt` (including after tapping
     * "Reset to default"). Any stored value equal to [builtInPrompt] (trimmed) normalizes to `""`
     * so upgrading users see a clean empty additional-instructions box instead of duplicating the
     * built-in prompt.
     */
    fun normalizeAdditionalPrompt(
        stored: String?,
        builtInPrompt: String,
    ): String {
        if (stored.isNullOrBlank()) return ""
        if (stored.trim() == builtInPrompt.trim()) return ""
        return stored
    }

    /**
     * Builds the effective base system prompt passed to the model (before the A2UI section).
     *
     * When [additional] is blank or normalizes to blank, returns [builtInPrompt] byte-for-byte so
     * the baked `gemma4_prefix.kv` fast path continues to match.
     */
    fun buildEffectiveSystemPrompt(
        builtInPrompt: String,
        additional: String?,
    ): String {
        val normalized = normalizeAdditionalPrompt(additional, builtInPrompt).trim()
        if (normalized.isEmpty()) return builtInPrompt
        return "$builtInPrompt\n\n$ADDITIONAL_SECTION_HEADER\n$normalized"
    }
}
