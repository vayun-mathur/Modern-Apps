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
        assertEquals(78, ASSISTANT_TOOL_SPECS.size)
        assertTrue(header <= MAX_HEADER_CHARS, "header=$header over budget $MAX_HEADER_CHARS")
    }

    /**
     * The checked-in bake input must be byte-identical to the header the engine seeds at
     * runtime, or the baked `gemma4_prefix.kv` digest-rejects on every device and the
     * header is re-prefilled on every cold start. Regenerate and rebake on failure:
     * `cargo run --offline --release -p modelrunner --example bake_gemma4_prefix -- ...`
     * (see `scripts/ml/upload_gemma4.py`).
     */
    @Test fun bakedPrefixInputMatchesRuntimeHeader() {
        val system = InferenceService.DEFAULT_SYSTEM_PROMPT + "\n\n" + AssistantCatalog.PROMPT_SECTION
        val declared = declareGemma4Tools(ASSISTANT_TOOL_SPECS.map { it.toDeclaration() })
        val expected = prefixHeader(system, declared)
        var dir: java.io.File? = java.io.File(System.getProperty("user.dir")).absoluteFile
        var bakeInput: java.io.File? = null
        while (dir != null && bakeInput == null) {
            val candidate = java.io.File(dir, "scripts/ml/gemma4_prefix.txt")
            if (candidate.isFile) bakeInput = candidate
            dir = dir.parentFile
        }
        val file = requireNotNull(bakeInput) { "scripts/ml/gemma4_prefix.txt not found above ${System.getProperty("user.dir")}" }
        assertEquals(expected, file.readText(), "bake input drifted from the runtime header; regenerate gemma4_prefix.txt and rebake gemma4_prefix.kv")
    }

    companion object {
        const val MAX_HEADER_CHARS = 25_600
        // 24,500 at 54 tools; +500 for photos_search_photos (55 tools).
        // 24,500 covered 54 tools (24,491 measured); the 55th tool
        // (files_search_files, +~390 chars declared) raises the pin to
        // 25,000 so the budget still fails on any further silent growth.
    }
}
