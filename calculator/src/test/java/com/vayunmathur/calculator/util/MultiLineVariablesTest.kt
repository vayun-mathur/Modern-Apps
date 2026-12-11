package com.vayunmathur.calculator.util

import com.vayunmathur.calculator.domain.Quantity
import com.vayunmathur.calculator.platform.CalculatorTab
import com.vayunmathur.calculator.platform.HistoryEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MultiLineVariablesTest {
    @Test
    fun assignmentStoresVariableForLaterLines() {
        val tab = CalculatorTab()
        tab.updateInput("d=5")
        assertEquals("5", tab.preview)
        tab.evaluate()
        assertEquals(5.0, tab.lastAnswer, 0.0)
        assertEquals(HistoryEntry("d=5", "5"), tab.history[0])
        assertEquals(mapOf("d" to "5"), tab.uiState.variables)

        tab.updateInput("d*2")
        assertEquals("10", tab.preview)
        tab.evaluate()
        assertEquals(10.0, tab.lastAnswer, 0.0)
        assertEquals(HistoryEntry("d*2", "10"), tab.history[0])
    }

    @Test
    fun assigningIsNameEqualsValueThenEnter() {
        val tab = CalculatorTab()
        // Dropup selection inserts just the name; the literal `=` key builds
        // the assignment; Enter (evaluate) performs it.
        tab.insertVariable("d")
        assertEquals("d", tab.input)
        tab.append("=")
        tab.append("5")
        assertEquals("d=5", tab.input)
        assertEquals("5", tab.preview)
        tab.evaluate()
        assertEquals(5.0, tab.lastAnswer, 0.0)
        assertEquals(mapOf("d" to "5"), tab.uiState.variables)

        // The assigned variable is usable in a later line.
        tab.updateInput("d*2")
        tab.evaluate()
        assertEquals(10.0, tab.lastAnswer, 0.0)
    }

    @Test
    fun dropupSelectionMidExpressionInsertsJustTheNameAsOperand() {
        val tab = CalculatorTab()
        tab.updateInput("d=3")
        tab.evaluate()
        tab.updateInput("2+")
        tab.insertVariable("d")
        assertEquals("2+d", tab.input)
        tab.evaluate()
        assertEquals(5.0, tab.lastAnswer, 0.0)
    }

    @Test
    fun nameThenEnterShowsTheVariablesValue() {
        val tab = CalculatorTab()
        tab.updateInput("d=5")
        tab.evaluate()
        // A bare name line is not an assignment: Enter just reads it.
        // (Clear first: evaluate seeds the input with the result token.)
        tab.clear()
        tab.insertVariable("d")
        assertEquals("d", tab.input)
        tab.evaluate()
        assertEquals(5.0, tab.lastAnswer, 0.0)
        assertEquals(HistoryEntry("d", "5"), tab.history[0])
        assertEquals(mapOf("d" to "5"), tab.uiState.variables)
    }

    @Test
    fun expressionThenEnterEvaluatesWithoutAssigning() {
        val tab = CalculatorTab()
        tab.updateInput("d=5")
        tab.evaluate()
        tab.updateInput("d+1")
        tab.evaluate()
        assertEquals(6.0, tab.lastAnswer, 0.0)
        assertEquals(HistoryEntry("d+1", "6"), tab.history[0])
        // Still 5: `d+1` + Enter evaluated, it did not assign.
        assertEquals(mapOf("d" to "5"), tab.uiState.variables)
    }

    @Test
    fun enterNeverAssignsUnlessLineIsLeadingNameEqualsExpression() {
        val tab = CalculatorTab()
        // `d=` with no value: pressing Enter assigns nothing.
        tab.updateInput("d=")
        tab.evaluate()
        assertTrue(tab.history.isEmpty())
        assertEquals("d=", tab.input)
        assertTrue(tab.uiState.variables.isEmpty())
        // A leading `=` is not an assignment either.
        tab.updateInput("=5")
        tab.evaluate()
        assertTrue(tab.history.isEmpty())
        assertTrue(tab.uiState.variables.isEmpty())
    }

    @Test
    fun dropupSelectionRejectsReservedAndNonAssignableNames() {
        for (name in listOf(
            "e",
            "m",
            "g",
            "x",
            "c",
            "k",
            "l",
            "s",
            "A",
            "D",
            "pi",
            "ans",
            "sin",
            "log",
            "radius",
            "",
        )) {
            val tab = CalculatorTab()
            tab.insertVariable(name)
            assertEquals("", tab.input, name)
            assertTrue(tab.uiState.variables.isEmpty(), name)
        }
    }

    @Test
    fun zAssignmentWorksAndProhibitedXAssignmentIsRejected() {
        val tab = CalculatorTab()
        // `x` is the graph free variable: it can never be assigned.
        tab.updateInput("x=5")
        tab.evaluate()
        assertTrue(tab.history.isEmpty())
        assertEquals("x=5", tab.input)
        assertTrue(tab.uiState.variables.isEmpty())

        tab.updateInput("")
        tab.insertVariable("z")
        tab.append("=")
        tab.append("7")
        tab.evaluate()
        assertEquals("7", tab.uiState.variables["z"])
        tab.updateInput("z*2")
        tab.evaluate()
        assertEquals(14.0, tab.lastAnswer, 0.0)
    }

    @Test
    fun unitSpellingCannotBeAssignedAndKeepsItsUnitMeaning() {
        val tab = CalculatorTab()
        // `h` is hour, `m` is metre: assignment to either is rejected the
        // same way as `e=5`, and the letters keep their unit meaning.
        for (src in listOf("h=5", "m=5", "g=5")) {
            val fresh = CalculatorTab()
            fresh.updateInput(src)
            fresh.evaluate()
            assertTrue(fresh.history.isEmpty(), src)
            assertEquals(src, fresh.input, src)
            assertTrue(fresh.uiState.variables.isEmpty(), src)
        }
        tab.updateInput("2h")
        tab.evaluate()
        assertEquals(7200.0, tab.lastAnswer, 0.0)
    }

    @Test
    fun assignmentToEachProhibitedLetterIsRejected() {
        for (name in com.vayunmathur.calculator.domain.Expression.prohibitedSingleLetterVariableNames) {
            val tab = CalculatorTab()
            tab.updateInput("$name=5")
            tab.evaluate()
            assertTrue(tab.history.isEmpty(), name)
            assertEquals("$name=5", tab.input, name)
            assertTrue(tab.uiState.variables.isEmpty(), name)
            val picker = CalculatorTab()
            picker.insertVariable(name)
            assertEquals("", picker.input, name)
        }
    }

    @Test
    fun preExistingProhibitedAssignmentIsIgnoredOnReevaluation() {
        // Simulate a stored assignment from before the ban: the history
        // line `m=5` plus its variable. Re-evaluating a later allowed
        // line drops `m` instead of failing or resurrecting it.
        val tab = CalculatorTab()
        tab.history.add(HistoryEntry("m=5", "5"))
        tab.variables["m"] =
            Quantity
                .scalar(5.0)
        tab.updateInput("d=2")
        tab.evaluate()
        assertEquals(mapOf("d" to "2"), tab.uiState.variables)
        assertEquals(2.0, tab.lastAnswer, 0.0)
    }

    @Test
    fun implicitMultiplicationAndReassignment() {
        val tab = CalculatorTab()
        tab.updateInput("d=3")
        tab.evaluate()
        tab.updateInput("2d")
        tab.evaluate()
        assertEquals(6.0, tab.lastAnswer, 0.0)
        tab.updateInput("d=4")
        tab.evaluate()
        tab.updateInput("2d")
        tab.evaluate()
        assertEquals(8.0, tab.lastAnswer, 0.0)
    }

    @Test
    fun editingAnAssignmentLineRecomputesLaterLines() {
        val tab = CalculatorTab()
        tab.updateInput("d=5")
        tab.evaluate()
        tab.updateInput("d*2")
        tab.evaluate()
        assertEquals(2, tab.history.size)

        tab.editHistory(tab.history[1])
        assertEquals("d=5", tab.input)
        tab.updateInput("d=6")
        tab.evaluate()

        // The edited line is replaced, not appended, and the line that
        // depended on it is re-evaluated in order.
        assertEquals(2, tab.history.size)
        assertEquals(HistoryEntry("d*2", "12"), tab.history[0])
        assertEquals(HistoryEntry("d=6", "6"), tab.history[1])
        assertEquals(mapOf("d" to "6"), tab.uiState.variables)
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
        for (src in listOf(
            "e=5",
            "m=5",
            "g=5",
            "x=5",
            "c=5",
            "k=5",
            "l=5",
            "s=5",
            "t=5",
            "h=5",
            "A=5",
            "D=5",
            "pi=3",
            "sin=1",
            "ans=1",
            "d+1",
        )) {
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
        tab.updateInput("d=2")
        tab.evaluate()
        tab.updateInput("p=d*3")
        tab.evaluate()
        assertEquals(6.0, tab.lastAnswer, 0.0)
        tab.updateInput("p+ans")
        tab.evaluate()
        assertEquals(12.0, tab.lastAnswer, 0.0)
    }

    @Test
    fun clearKeepsVariablesLikeMemory() {
        val tab = CalculatorTab()
        tab.updateInput("d=5")
        tab.evaluate()
        tab.clear()
        tab.updateInput("d+1")
        assertEquals("6", tab.preview)
    }

    @Test
    fun capitalOnlyLettersAssignAndReadBack() {
        for (name in listOf("a", "b", "f", "j", "n", "v", "w")) {
            val tab = CalculatorTab()
            tab.updateInput("$name=5")
            tab.evaluate()
            assertEquals("5", tab.uiState.variables[name], name)
            tab.updateInput("$name*2")
            tab.evaluate()
            assertEquals(10.0, tab.lastAnswer, 0.0, name)
        }
    }

    @Test
    fun lowercaseReservedLettersStillCannotBeAssigned() {
        for (name in listOf("c", "e", "g", "h", "k", "l", "m", "s", "t", "x")) {
            val tab = CalculatorTab()
            tab.updateInput("$name=5")
            tab.evaluate()
            assertTrue(tab.history.isEmpty(), name)
            assertEquals("$name=5", tab.input, name)
            assertTrue(tab.uiState.variables.isEmpty(), name)
        }
    }

    @Test
    fun uppercaseUnitExpressionsAreNotEatenAsVariables() {
        val tab = CalculatorTab()
        tab.updateInput("a=5")
        tab.evaluate()
        assertEquals("5", tab.uiState.variables["a"])
        // `2A` is two amperes (base value 2), not 2*a = 10.
        tab.updateInput("2A")
        tab.evaluate()
        assertEquals(2.0, tab.lastAnswer, 0.0)
        // `2M` has no single-letter token: it is not eaten as 2*m either.
        val fresh = CalculatorTab()
        fresh.updateInput("2M")
        fresh.evaluate()
        assertTrue(fresh.history.isEmpty())
        assertEquals("2M", fresh.input)
    }
}
