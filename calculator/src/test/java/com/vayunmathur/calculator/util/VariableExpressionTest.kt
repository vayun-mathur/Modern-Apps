package com.vayunmathur.calculator.util

import com.vayunmathur.calculator.domain.Expression
import com.vayunmathur.calculator.domain.ExpressionError
import com.vayunmathur.calculator.domain.Quantity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VariableExpressionTest {
    @Test
    fun namedVariableEvaluatesFromSuppliedValues() {
        val expr = Expression.parse("a*2+b", knownVariables = setOf("a", "b"))
        val vars = mapOf("a" to Quantity.scalar(3.0), "b" to Quantity.scalar(1.0))
        assertEquals(7.0, expr.eval(variables = vars))
    }

    @Test
    fun implicitMultiplicationByNamedVariable() {
        val expr = Expression.parse("2a", knownVariables = setOf("a"))
        assertEquals(6.0, expr.eval(variables = mapOf("a" to Quantity.scalar(3.0))))
    }

    @Test
    fun unknownBareSymbolStillFailsWithoutKnownVariables() {
        assertFailsWith<ExpressionError> { Expression.parse("y").eval() }
        assertFailsWith<ExpressionError> { Expression.parse("a+1").eval() }
    }

    @Test
    fun knownVariableMissingAtEvalTimeFailsAsExpressionError() {
        val expr = Expression.parse("a+1", knownVariables = setOf("a"))
        assertFailsWith<ExpressionError> { expr.eval() }
    }

    @Test
    fun variableNamesAreCaseInsensitive() {
        val expr = Expression.parse("A+1", knownVariables = setOf("a"))
        assertEquals(4.0, expr.eval(variables = mapOf("a" to Quantity.scalar(3.0))))
    }

    @Test
    fun reservedNamesCannotBeVariables() {
        // Only genuinely reserved names are excluded: `e` (Euler's constant)
        // and the multi-letter reserved words (constants, `ans`, functions,
        // multi-letter unit tokens).
        for (name in listOf("theta", "ans", "pi", "e", "tau", "phi", "sin", "log", "km")) {
            assertFalse(Expression.isVariableNameAvailable(name), name)
        }
        assertTrue(Expression.isVariableNameAvailable("a"))
        assertTrue(Expression.isVariableNameAvailable("radius"))
        assertFalse(Expression.isVariableNameAvailable("2a"))
        assertFalse(Expression.isVariableNameAvailable(""))
    }

    @Test
    fun singleLettersIncludingXAndUnitSpellingsCanBeVariables() {
        // The dropup offers a-z (minus `e`); single letters that are also
        // unit spellings or the graph free variable are assignable in the
        // calculator tab, where variable position wins.
        for (name in listOf("x", "z", "t", "c", "g", "h", "k", "m", "s")) {
            assertTrue(Expression.isVariableNameAvailable(name), name)
        }
    }

    @Test
    fun xIsAVariableOnlyWhenKnownOtherwiseTheFreeVariable() {
        // Calculator-tab scoping: with `x` among the known variables it is a
        // named variable; without them (the graph paths) it stays the free
        // variable, unchanged.
        val asVariable = Expression.parse("x*2", knownVariables = setOf("x"))
        assertEquals(6.0, asVariable.eval(variables = mapOf("x" to Quantity.scalar(3.0))))
        assertEquals(8.0, Expression.parse("x*2").eval(variable = 4.0))
    }

    @Test
    fun assignedVariableWinsOverUnitSpellingInVariablePosition() {
        // `g` is gram, but once the calculator tab knows it as a variable,
        // the variable wins; with no known variable it stays the unit.
        val asVariable = Expression.parse("2g", knownVariables = setOf("g"))
        assertEquals(10.0, asVariable.eval(variables = mapOf("g" to Quantity.scalar(5.0))))
        assertEquals(0.002, Expression.parse("2g").evalQuantity().baseValue, 1e-12)
    }

    @Test
    fun assignableNamesAreEverySingleLetterExceptE() {
        // The dropup is not limited by the keypad's 2nd-layer letters: it
        // offers a-z, with only `e` (Euler's constant) excluded.
        assertEquals(
            ('a'..'z').map { it.toString() }.filter { it != "e" },
            Expression.assignableVariableNames,
        )
        assertTrue(Expression.assignableVariableNames.all { Expression.isVariableNameAvailable(it) })
    }
}
