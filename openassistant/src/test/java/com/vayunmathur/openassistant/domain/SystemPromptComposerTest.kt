package com.vayunmathur.openassistant.domain

import com.vayunmathur.openassistant.util.DEFAULT_SYSTEM_PROMPT_TEXT
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SystemPromptComposerTest {
    @Test
    fun blankAdditionalPromptReturnsExactBuiltInPrompt() {
        assertEquals(
            DEFAULT_SYSTEM_PROMPT_TEXT,
            SystemPromptComposer.buildEffectiveSystemPrompt(DEFAULT_SYSTEM_PROMPT_TEXT, null),
        )
        assertEquals(
            DEFAULT_SYSTEM_PROMPT_TEXT,
            SystemPromptComposer.buildEffectiveSystemPrompt(DEFAULT_SYSTEM_PROMPT_TEXT, ""),
        )
        assertEquals(
            DEFAULT_SYSTEM_PROMPT_TEXT,
            SystemPromptComposer.buildEffectiveSystemPrompt(DEFAULT_SYSTEM_PROMPT_TEXT, "   \n\t  "),
        )
    }

    @Test
    fun legacyStoredBuiltInPromptNormalizesToEmptyWithoutDuplication() {
        assertEquals(
            "",
            SystemPromptComposer.normalizeAdditionalPrompt(
                DEFAULT_SYSTEM_PROMPT_TEXT,
                DEFAULT_SYSTEM_PROMPT_TEXT,
            ),
        )
        assertEquals(
            "",
            SystemPromptComposer.normalizeAdditionalPrompt(
                "  $DEFAULT_SYSTEM_PROMPT_TEXT\n",
                DEFAULT_SYSTEM_PROMPT_TEXT,
            ),
        )
        assertEquals(
            DEFAULT_SYSTEM_PROMPT_TEXT,
            SystemPromptComposer.buildEffectiveSystemPrompt(
                DEFAULT_SYSTEM_PROMPT_TEXT,
                DEFAULT_SYSTEM_PROMPT_TEXT,
            ),
        )
    }

    @Test
    fun customInstructionsAreAppendedAfterLockedBuiltInPrompt() {
        val effective =
            SystemPromptComposer.buildEffectiveSystemPrompt(
                DEFAULT_SYSTEM_PROMPT_TEXT,
                "  Always reply in concise bullet points.  ",
            )
        assertTrue(effective.startsWith(DEFAULT_SYSTEM_PROMPT_TEXT))
        assertEquals(
            "$DEFAULT_SYSTEM_PROMPT_TEXT\n\nAdditional user instructions:\nAlways reply in concise bullet points.",
            effective,
        )
    }
}
