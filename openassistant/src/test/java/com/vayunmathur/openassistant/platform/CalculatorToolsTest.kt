package com.vayunmathur.openassistant.platform

import com.vayunmathur.library.intents.calculator.ConvertUnitResultData
import com.vayunmathur.library.intents.calculator.EvaluateResultData
import com.vayunmathur.openassistant.domain.ASSISTANT_TOOL_SPECS
import com.vayunmathur.openassistant.domain.ToolRisk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Host-side calculator tools: spec shape and one-line summaries. */
class CalculatorToolsTest {

    @Test
    fun calculatorSpecsAreReadToolsWithExpectedParams() {
        val evaluate = ASSISTANT_TOOL_SPECS.first { it.name == "calculator_evaluate" }
        assertEquals(ToolRisk.READ, evaluate.risk)
        assertEquals(listOf("expression"), evaluate.params.map { it.name })
        assertTrue(evaluate.params.single().required)

        val convert = ASSISTANT_TOOL_SPECS.first { it.name == "calculator_convert_unit" }
        assertEquals(ToolRisk.READ, convert.risk)
        assertEquals(listOf("value", "from_unit", "to_unit"), convert.params.map { it.name })
        assertTrue(convert.params.all { it.required })
    }

    @Test
    fun evaluateSummaryPassesThroughResultOrError() {
        assertEquals("14", summarizeEvaluateResult(EvaluateResultData(result = "14")))
        assertEquals(
            "Error: expression too long",
            summarizeEvaluateResult(EvaluateResultData(error = "expression too long")),
        )
    }

    @Test
    fun convertSummaryRendersOneLine() {
        val summary = summarizeConvertUnitResult(
            5.0, "km",
            ConvertUnitResultData(result = 3.106855961, unit = "mi", rate = 0.621371192),
        )
        assertEquals("5 km = 3.106855961 mi", summary)
    }

    @Test
    fun convertSummaryPassesThroughError() {
        assertEquals(
            "Error: unknown unit 'furlong'",
            summarizeConvertUnitResult(1.0, "km", ConvertUnitResultData(error = "unknown unit 'furlong'")),
        )
    }
}
