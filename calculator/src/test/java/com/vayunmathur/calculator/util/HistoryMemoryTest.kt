package com.vayunmathur.calculator.util

import com.vayunmathur.calculator.platform.CalculatorTab
import com.vayunmathur.calculator.platform.HistoryEntry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HistoryMemoryTest {

    @Test
    fun evaluatePushesNewestFirst() {
        val tab = CalculatorTab()
        tab.updateInput("2+3")
        tab.evaluate()
        tab.updateInput("10-4")
        tab.evaluate()
        assertEquals(2, tab.history.size)
        assertEquals(HistoryEntry("10-4", "6"), tab.history[0])
        assertEquals(HistoryEntry("2+3", "5"), tab.history[1])
    }

    @Test
    fun blankInputEvaluatesToNothing() {
        val tab = CalculatorTab()
        tab.evaluate()
        assertTrue(tab.history.isEmpty())
        assertEquals(0.0, tab.lastAnswer)
    }

    @Test
    fun invalidInputLeavesHistoryAndInputAlone() {
        val tab = CalculatorTab()
        tab.updateInput("1+")
        tab.evaluate()
        assertTrue(tab.history.isEmpty())
        assertEquals("1+", tab.input)
    }

    @Test
    fun infiniteResultIsNotRecorded() {
        val tab = CalculatorTab()
        tab.updateInput("1/0")
        assertEquals("∞", tab.preview)
        tab.evaluate()
        // Before the fix this recorded "∞" and replaced the input with
        // that glyph, which the parser cannot read back.
        assertTrue(tab.history.isEmpty())
        assertEquals("1/0", tab.input)
        assertEquals(0.0, tab.lastAnswer)
    }

    @Test
    fun nanResultIsNotRecorded() {
        val tab = CalculatorTab()
        tab.updateInput("0/0")
        tab.evaluate()
        assertTrue(tab.history.isEmpty())
        assertEquals("0/0", tab.input)
    }

    @Test
    fun ansThreadsThroughEvaluations() {
        val tab = CalculatorTab()
        tab.updateInput("2+3")
        tab.evaluate()
        tab.updateInput("ans*2")
        tab.evaluate()
        assertEquals(10.0, tab.lastAnswer)
        assertEquals(HistoryEntry("ans*2", "10"), tab.history[0])
    }

    @Test
    fun ansAfterAnAbsoluteTemperatureIsItsKelvinValueWhateverUnitWasTyped() {
        // Regression: the result displays as 373.15 K for all three spellings,
        // but `ans` stored the raw Quantity.value — 100 for Celsius and
        // 117.77… for Fahrenheit (212 × 5/9, offset dropped) — so a following
        // `ans` calculation silently used a number that was the answer in
        // no unit at all.
        for (src in listOf("100degC", "212degF", "373.15K")) {
            val tab = CalculatorTab()
            tab.updateInput(src)
            tab.evaluate()
            assertEquals("373.15\u202FK", tab.history[0].result, "display for $src")
            assertEquals(373.15, tab.lastAnswer, 1e-9, "ans after $src")
            tab.clear()
            tab.updateInput("ans-273.15")
            tab.evaluate()
            assertEquals(100.0, tab.lastAnswer, 1e-9, "ans-273.15 after $src")
        }
    }

    @Test
    fun memoryAfterAnAbsoluteTemperatureIsItsKelvinValueWhateverUnitWasTyped() {
        // Same stored-scalar bug through M+: the register folded the preview
        // via eval(), so it too must see the kelvin magnitude.
        for (src in listOf("100degC", "212degF", "373.15K")) {
            val tab = CalculatorTab()
            tab.updateInput(src)
            tab.memoryAdd()
            assertEquals(373.15, tab.memory, 1e-9, "memory after $src")
        }
    }

    @Test
    fun fractionalPowerEvaluatesAndRecords() {
        val tab = CalculatorTab()
        tab.updateInput("4^0.5")
        assertEquals("2", tab.preview)
        tab.evaluate()
        assertEquals(2.0, tab.lastAnswer, 0.0)
        assertEquals(HistoryEntry("4^0.5", "2"), tab.history[0])
    }

    @Test
    fun memoryAddAndSubtractFoldPreview() {
        val tab = CalculatorTab()
        tab.updateInput("5")
        tab.memoryAdd()
        assertEquals(5.0, tab.memory)
        tab.updateInput("2")
        tab.memorySubtract()
        assertEquals(3.0, tab.memory)
        tab.memoryClear()
        assertEquals(0.0, tab.memory)
    }

    @Test
    fun memoryIgnoresInvalidInput() {
        val tab = CalculatorTab()
        tab.updateInput("1+")
        tab.memoryAdd()
        assertEquals(0.0, tab.memory)
        tab.clear()
        tab.memorySubtract()
        assertEquals(0.0, tab.memory)
    }

    @Test
    fun evaluatedScientificResultSeedsInputInReparsableForm() {
        val tab = CalculatorTab()
        tab.updateInput("10^12")
        tab.evaluate()
        // Before the fix the input became the display form "1e+12", which
        // re-parses as 1*e+12; the preview then read 14.718...
        assertEquals("1E+12", tab.input)
        assertEquals("1e+12", tab.preview)
        assertEquals(1e12, tab.lastAnswer, 0.0)

        val small = CalculatorTab()
        small.updateInput("1/10000000")
        small.evaluate()
        assertEquals("1E-7", small.input)
        assertEquals("1e-7", small.preview)
    }

    @Test
    fun memoryRecallOfScientificValueSeedsInputInReparsableForm() {
        val tab = CalculatorTab()
        tab.updateInput("10^12")
        tab.memoryAdd()
        tab.clear()
        tab.memoryRecall()
        assertEquals("1E+12", tab.input)
        assertEquals("1e+12", tab.preview)
    }

    @Test
    fun memoryRecallInsertsFormattedValue() {
        val tab = CalculatorTab()
        tab.updateInput("8")
        tab.memoryAdd()
        tab.clear()
        tab.memoryRecall()
        assertEquals("8", tab.input)
    }

    @Test
    fun useHistorySeedsTokenFormNotPrettySymbols() {
        val tab = CalculatorTab()
        tab.updateInput("0degC")
        tab.selectOutputUnit("degC")
        tab.evaluate()
        // The history row shows the pretty symbol form, which the parser
        // cannot read ('°' is not a token character); tapping it must seed
        // the ASCII token form instead.
        assertEquals("0\u202F°C", tab.history[0].result)
        assertEquals("0 degC", tab.history[0].resultToken)
        tab.clear()
        tab.useHistory(tab.history[0])
        assertEquals("0 degC", tab.input)
        // The cleared tab falls back to the default output unit (K); what
        // matters is that the seeded input re-parses to the same quantity
        // instead of failing on the '°' symbol and blanking the preview.
        assertEquals("273.15\u202FK", tab.preview)
    }

    @Test
    fun useHistorySeedsInstantTokenNotLocalisedDate() {
        val tab = CalculatorTab()
        tab.insertInstant(1000000L)
        tab.evaluate()
        assertEquals("#1000000", tab.history[0].resultToken)
        tab.clear()
        tab.useHistory(tab.history[0])
        assertEquals("#1000000", tab.input)
        assertTrue(tab.preview.isNotEmpty())
    }

    @Test
    fun useHistorySeedsInputFromResult() {
        val tab = CalculatorTab()
        tab.updateInput("2+3")
        tab.evaluate()
        tab.useHistory(tab.history[0])
        assertEquals("5", tab.input)
    }

    @Test
    fun fractionalInstantSurvivesEvaluateAndHistoryReuse() {
        val tab = CalculatorTab()
        tab.updateInput("#1000000 + 500ms")
        tab.evaluate()
        assertEquals(1000000.5, tab.lastAnswer, 0.0)
        // The recorded token and the re-seeded input must still name the
        // half-second instant, not the whole second below it.
        assertEquals("#1000000.5", tab.history[0].resultToken)
        assertEquals("#1000000.5", tab.input)
        val entry = tab.history[0]
        // Pressing = again on the seeded result must not move the answer.
        tab.evaluate()
        assertEquals(1000000.5, tab.lastAnswer, 0.0)
        tab.clear()
        tab.useHistory(entry)
        assertEquals("#1000000.5", tab.input)
    }

    @Test
    fun insertInstantAppendsEpochToken() {
        val tab = CalculatorTab()
        tab.insertInstant(1000000L)
        assertEquals("#1000000", tab.input)
    }

    @Test
    fun backspaceAndClearEditInput() {
        val tab = CalculatorTab()
        tab.append("12")
        tab.backspace()
        assertEquals("1", tab.input)
        tab.clear()
        assertEquals("", tab.input)
        assertEquals("", tab.preview)
    }
}
