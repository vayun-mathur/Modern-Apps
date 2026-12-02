package com.vayunmathur.openassistant.domain

import com.vayunmathur.library.ml.declareGemma4Tools
import com.vayunmathur.openassistant.platform.AssistantCatalog
import com.vayunmathur.openassistant.platform.toDeclaration
import com.vayunmathur.openassistant.util.InferenceService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The system header (prompt + A2UI section + tool declarations) is prefilled
 * on every cold turn and occupies context before any history, so its size
 * crowds out history and slows every first turn. This pins the budget so it
 * cannot silently regrow: adding a tool means raising [MAX_HEADER_CHARS]
 * explicitly in the same change, as the two maps place tools did.
 */
class PromptBudgetTest {

    @Test fun headerStaysWithinBudget() {
        val declared = declareGemma4Tools(ASSISTANT_TOOL_SPECS.map { it.toDeclaration() })
        val header = declared.length + InferenceService.DEFAULT_SYSTEM_PROMPT.length +
            AssistantCatalog.PROMPT_SECTION.length
        println("HEADER declared=${declared.length} prompt=${InferenceService.DEFAULT_SYSTEM_PROMPT.length} a2ui=${AssistantCatalog.PROMPT_SECTION.length} total=$header")
        assertEquals(66, ASSISTANT_TOOL_SPECS.size)
        assertTrue(header <= MAX_HEADER_CHARS, "header=$header over budget $MAX_HEADER_CHARS")
    }

    companion object {
        const val MAX_HEADER_CHARS = 25_600
    }
}
