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
 * on every cold turn and occupies context before any history. At v2.6.11 it
 * was ~9.6k chars (25 tools); by HEAD it had grown to 26,483 chars (54 tools,
 * measured with this same arithmetic), crowding out history and slowing
 * every first turn. This pins the budget so it cannot silently regrow.
 * Adding `travel_get_trips` (55 tools) raised the measured header again, so
 * the pin moves with it; any further growth must trim declarations first.
 */
class PromptBudgetTest {

    @Test fun headerStaysWithinBudget() {
        val declared = declareGemma4Tools(ASSISTANT_TOOL_SPECS.map { it.toDeclaration() })
        val header = declared.length + InferenceService.DEFAULT_SYSTEM_PROMPT.length +
            AssistantCatalog.PROMPT_SECTION.length
        println("HEADER declared=${declared.length} prompt=${InferenceService.DEFAULT_SYSTEM_PROMPT.length} a2ui=${AssistantCatalog.PROMPT_SECTION.length} total=$header")
        assertEquals(74, ASSISTANT_TOOL_SPECS.size)
        assertTrue(header <= MAX_HEADER_CHARS, "header=$header over budget $MAX_HEADER_CHARS")
    }

    companion object {
        const val MAX_HEADER_CHARS = 25_600
        // 24,500 at 54 tools; +500 for photos_search_photos (55 tools).
        // 24,500 covered 54 tools (24,491 measured); the 55th tool
        // (files_search_files, +~390 chars declared) raises the pin to
        // 25,000 so the budget still fails on any further silent growth.
    }
}
