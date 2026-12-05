package com.vayunmathur.calculator.util

import com.vayunmathur.calculator.platform.CalculatorTab
import com.vayunmathur.calculator.platform.HistoryEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MultiLineVariablesTest {
    @Test
    fun assignmentStoresVariableForLaterLines() {
        val tab = CalculatorTab()
        tab.updateInput("a=5")
        assertEquals("5", tab.preview)
        tab.evaluate()
        assertEquals(5.0, tab.lastAnswer, 0.0)
        assertEquals(HistoryEntry("a=5", "5"), tab.history[0])
        assertEquals(mapOf("a" to "5"), tab.uiState.variables)

        tab.updateInput("a*2")
        assertEquals("10", tab.preview)
        tab.evaluate()
        assertEquals(10.0, tab.lastAnswer, 0.0)
        assertEquals(HistoryEntry("a*2", "10"), tab.history[0])
    }

    @Test
    fun assigningIsNameEqualsValueThenEnter() {
        val tab = CalculatorTab()
        // Dropup selection inserts just the name; the literal `=` key builds
        // the assignment; Enter (evaluate) performs it.
        tab.insertVariable("a")
        assertEquals("a", tab.input)
        tab.append("=")
        tab.append("5")
        assertEquals("a=5", tab.input)
        assertEquals("5", tab.preview)
        tab.evaluate()
        assertEquals(5.0, tab.lastAnswer, 0.0)
        assertEquals(mapOf("a" to "5"), tab.uiState.variables)

        // The assigned variable is usable in a later line.
        tab.updateInput("a*2")
        tab.evaluate()
        assertEquals(10.0, tab.lastAnswer, 0.0)
    }

    @Test
    fun dropupSelectionMidExpressionInsertsJustTheNameAsOperand() {
        val tab = CalculatorTab()
        tab.updateInput("a=3")
        tab.evaluate()
        tab.updateInput("2+")
        tab.insertVariable("a")
        assertEquals("2+a", tab.input)
        tab.evaluate()
        assertEquals(5.0, tab.lastAnswer, 0.0)
    }

    @Test
    fun nameThenEnterShowsTheVariablesValue() {
        val tab = CalculatorTab()
        tab.updateInput("a=5")
        tab.evaluate()
        // A bare name line is not an assignment: Enter just reads it.
        // (Clear first: evaluate seeds the input with the result token.)
        tab.clear()
        tab.insertVariable("a")
        assertEquals("a", tab.input)
        tab.evaluate()
        assertEquals(5.0, tab.lastAnswer, 0.0)
        assertEquals(HistoryEntry("a", "5"), tab.history[0])
        assertEquals(mapOf("a" to "5"), tab.uiState.variables)
    }

    @Test
    fun expressionThenEnterEvaluatesWithoutAssigning() {
        val tab = CalculatorTab()
        tab.updateInput("a=5")
        tab.evaluate()
        tab.updateInput("a+1")
        tab.evaluate()
        assertEquals(6.0, tab.lastAnswer, 0.0)
        assertEquals(HistoryEntry("a+1", "6"), tab.history[0])
        // Still 5: `a+1` + Enter evaluated, it did not assign.
        assertEquals(mapOf("a" to "5"), tab.uiState.variables)
    }

    @Test
    fun enterNeverAssignsUnlessLineIsLeadingNameEqualsExpression() {
        val tab = CalculatorTab()
        // `a=` with no value: pressing Enter assigns nothing.
        tab.updateInput("a=")
        tab.evaluate()
        assertTrue(tab.history.isEmpty())
        assertEquals("a=", tab.input)
        assertTrue(tab.uiState.variables.isEmpty())
        // A leading `=` is not an assignment either.
        tab.updateInput("=5")
        tab.evaluate()
        assertTrue(tab.history.isEmpty())
        assertTrue(tab.uiState.variables.isEmpty())
    }

    @Test
    fun dropupSelectionRejectsReservedAndNonAssignableNames() {
        for (name in listOf("e", "pi", "ans", "sin", "log", "radius", "")) {
            val tab = CalculatorTab()
            tab.insertVariable(name)
            assertEquals("", tab.input, name)
            assertTrue(tab.uiState.variables.isEmpty(), name)
        }
    }

    @Test
    fun xAndZAssignmentAndReadbackViaEnter() {
        // The owner's examples: `x=` and `z=` are real assignments, even
        // though `x` is the graph free variable outside the calculator tab.
        val tab = CalculatorTab()
        tab.insertVariable("x")
        tab.append("=")
        tab.append("5")
        tab.evaluate()
        assertEquals(mapOf("x" to "5"), tab.uiState.variables)
        tab.clear()
        tab.insertVariable("x")
        tab.evaluate()
        assertEquals(5.0, tab.lastAnswer, 0.0)
        assertEquals(HistoryEntry("x", "5"), tab.history[0])

        // Start clean: evaluate seeds the input with the result token.
        tab.clear()
        tab.insertVariable("z")
        tab.append("=")
        tab.append("7")
        tab.evaluate()
        assertEquals("7", tab.uiState.variables["z"])
        tab.updateInput("x+z")
        tab.evaluate()
        assertEquals(12.0, tab.lastAnswer, 0.0)
    }

    @Test
    fun unitSpellingVariableWinsInVariablePositionOnceAssigned() {
        val tab = CalculatorTab()
        // Before assignment `2h` is two hours; assigning `h` makes the
        // variable win in variable position (assignment target and later
        // references) in the calculator tab.
        tab.updateInput("h=5")
        tab.evaluate()
        assertEquals(mapOf("h" to "5"), tab.uiState.variables)
        tab.updateInput("2h")
        tab.evaluate()
        assertEquals(10.0, tab.lastAnswer, 0.0)
    }

    @Test
    fun implicitMultiplicationAndReassignment() {
        val tab = CalculatorTab()
        tab.updateInput("a=3")
        tab.evaluate()
        tab.updateInput("2a")
        tab.evaluate()
        assertEquals(6.0, tab.lastAnswer, 0.0)
        tab.updateInput("a=4")
        tab.evaluate()
        tab.updateInput("2a")
        tab.evaluate()
        assertEquals(8.0, tab.lastAnswer, 0.0)
    }

    @Test
    fun editingAnAssignmentLineRecomputesLaterLines() {
        val tab = CalculatorTab()
        tab.updateInput("a=5")
        tab.evaluate()
        tab.updateInput("a*2")
        tab.evaluate()
        assertEquals(2, tab.history.size)

        tab.editHistory(tab.history[1])
        assertEquals("a=5", tab.input)
        tab.updateInput("a=6")
        tab.evaluate()

        // The edited line is replaced, not appended, and the line that
        // depended on it is re-evaluated in order.
        assertEquals(2, tab.history.size)
        assertEquals(HistoryEntry("a*2", "12"), tab.history[0])
        assertEquals(HistoryEntry("a=6", "6"), tab.history[1])
        assertEquals(mapOf("a" to "6"), tab.uiState.variables)
    }

    @Test
    fun editingAPlainLineReplacesItInPlace() {
        val tab = CalculatorTab()
        tab.updateInput("2+3")
        tab.evaluate()
        tab.updateInput("10-4")
        tab.evaluate()
        tab.editHistory(tab.history[1])
        assertEquals("2+3", tab.input)
        tab.updateInput("2+4")
        tab.evaluate()
        assertEquals(2, tab.history.size)
        assertEquals(HistoryEntry("2+4", "6"), tab.history[1])
        assertEquals(HistoryEntry("10-4", "6"), tab.history[0])
    }

    @Test
    fun reservedOrUnknownNamesDoNotEvaluate() {
        for (src in listOf("e=5", "pi=3", "sin=1", "ans=1", "a+1")) {
            val tab = CalculatorTab()
            tab.updateInput(src)
            tab.evaluate()
            assertTrue(tab.history.isEmpty(), src)
            assertEquals(src, tab.input, src)
        }
    }

    @Test
    fun assignmentCanUsePreviousVariableAndAns() {
        val tab = CalculatorTab()
        tab.updateInput("a=2")
        tab.evaluate()
        tab.updateInput("b=a*3")
        tab.evaluate()
        assertEquals(6.0, tab.lastAnswer, 0.0)
        tab.updateInput("b+ans")
        tab.evaluate()
        assertEquals(12.0, tab.lastAnswer, 0.0)
    }

    @Test
    fun clearKeepsVariablesLikeMemory() {
        val tab = CalculatorTab()
        tab.updateInput("a=5")
        tab.evaluate()
        tab.clear()
        tab.updateInput("a+1")
        assertEquals("6", tab.preview)
    }
}
