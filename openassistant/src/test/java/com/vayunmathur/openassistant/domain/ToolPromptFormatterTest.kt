package com.vayunmathur.openassistant.domain

import com.vayunmathur.library.ml.declareGemma4Tools
import com.vayunmathur.openassistant.platform.AssistantCatalog
import com.vayunmathur.openassistant.platform.toDeclaration
import com.vayunmathur.openassistant.util.InferenceService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ToolPromptFormatterTest {
    private val defaultSystem: String
        get() = InferenceService.DEFAULT_SYSTEM_PROMPT + "\n\n" + AssistantCatalog.PROMPT_SECTION

    @Test
    fun legacyFormatIsByteIdenticalToGemma4Declaration() {
        val fromFormatter = ToolPromptFormatter.formatLegacyTools(ASSISTANT_TOOL_SPECS)
        val fromLibrary = declareGemma4Tools(ASSISTANT_TOOL_SPECS.map { it.toDeclaration() })
        assertEquals(fromLibrary, fromFormatter)
    }

    @Test
    fun everyToolHasUntruncatedDescriptionWithoutMidWordCutoffs() {
        assertEquals(78, ASSISTANT_TOOL_SPECS.size)
        for (spec in ASSISTANT_TOOL_SPECS) {
            val desc = ToolPromptFormatter.descriptionFor(spec)
            assertTrue(desc.isNotBlank(), "blank description for ${spec.name}")
            assertTrue(desc.endsWith("."), "description for ${spec.name} should be complete sentence: $desc")
            assertFalse(desc.endsWith(" in the"), "mid-clause cutoff in ${spec.name}: $desc")
            assertFalse(desc.endsWith(" prefer"), "mid-clause cutoff in ${spec.name}: $desc")
            assertFalse(desc.endsWith(" (max"), "mid-clause cutoff in ${spec.name}: $desc")
            assertFalse(desc.endsWith(" by"), "mid-clause cutoff in ${spec.name}: $desc")
        }
    }

    @Test
    fun compactFormatStripsEmptyParameterBoilerplateAndPreservesSchema() {
        val compact = ToolPromptFormatter.formatCompactTools(ASSISTANT_TOOL_SPECS)
        assertFalse(compact.contains("{description:<|\"|><|\"|>,type:<|\"|>"))
        assertFalse(compact.contains("parameters:{properties:{"))
        assertFalse(compact.contains(",type:<|\"|>OBJECT<|\"|>"))

        for (spec in ASSISTANT_TOOL_SPECS) {
            val line = ToolPromptFormatter.formatCompactTool(spec)
            assertTrue(line.startsWith("<|tool>${spec.name}("), "missing header for ${spec.name}: $line")
            assertTrue(line.endsWith("<tool|>"), "missing close marker for ${spec.name}: $line")
            for (param in spec.params) {
                val typeChar = if (param.type == ToolParamType.NUMBER) "n" else "s"
                val reqStar = if (param.required) "*" else ""
                val token = "${param.name}:$typeChar$reqStar"
                assertTrue(line.contains(token), "missing param $token in $line")
                if (param.description.isNotBlank()) {
                    assertTrue(line.contains("(${param.description})"), "missing param desc in $line")
                }
            }
        }
    }

    @Test
    fun compactAndRoutedFormatsAchieveAtLeastFiftyPercentReduction() {
        val metrics = ToolPromptFormatter.measureCompaction(
            system = defaultSystem,
            specs = ASSISTANT_TOOL_SPECS,
            sampleQuery = "check my calendar and text Sarah",
        )
        println(
            "COMPACTION legacyHeader=${metrics.legacyHeaderChars} " +
                "compactHeader=${metrics.compactHeaderChars} " +
                "(${String.format("%.1f", metrics.compactHeaderReduction * 100)}%) " +
                "routedHeader=${metrics.routedHeaderChars} " +
                "(${String.format("%.1f", metrics.routedHeaderReduction * 100)}%) " +
                "legacyTools=${metrics.legacyToolsChars} " +
                "compactTools=${metrics.compactToolsChars} " +
                "(${String.format("%.1f", metrics.compactToolsReduction * 100)}%) " +
                "routedTools=${metrics.routedToolsChars}",
        )
        assertTrue(
            metrics.compactHeaderReduction >= 0.50,
            "compact header reduction ${metrics.compactHeaderReduction} < 50% " +
                "(legacy=${metrics.legacyHeaderChars}, compact=${metrics.compactHeaderChars})",
        )
        assertTrue(
            metrics.routedHeaderReduction >= 0.70,
            "routed header reduction ${metrics.routedHeaderReduction} < 70% " +
                "(legacy=${metrics.legacyHeaderChars}, routed=${metrics.routedHeaderChars})",
        )
        assertTrue(
            metrics.compactToolsReduction >= 0.60,
            "compact tools reduction ${metrics.compactToolsReduction} < 60%",
        )
    }

    @Test
    fun buildHeaderRespectsAllThreeModes() {
        val legacy = ToolPromptFormatter.buildHeader(defaultSystem, ASSISTANT_TOOL_SPECS, ToolPromptFormat.LEGACY_GEMMA4)
        val compact = ToolPromptFormatter.buildHeader(defaultSystem, ASSISTANT_TOOL_SPECS, ToolPromptFormat.COMPACT)
        val routed = ToolPromptFormatter.buildHeader(
            defaultSystem,
            ASSISTANT_TOOL_SPECS,
            ToolPromptFormat.COMPACT_ROUTED,
            query = "set an alarm for 7am",
        )
        assertNull(legacy.routeResult)
        assertNull(compact.routeResult)
        assertNotNull(routed.routeResult)
        assertEquals(78, legacy.selectedSpecs.size)
        assertEquals(78, compact.selectedSpecs.size)
        assertTrue(routed.selectedSpecs.size <= CORE_TOOL_NAMES.size + ToolRouter.DEFAULT_TOP_K)
        assertTrue(routed.selectedSpecs.any { it.name == "set_alarm" })
    }
}
