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
        val expr = Expression.parse("d*2+p", knownVariables = setOf("d", "p"))
        val vars = mapOf("d" to Quantity.scalar(3.0), "p" to Quantity.scalar(1.0))
        assertEquals(7.0, expr.eval(variables = vars))
    }

    @Test
    fun implicitMultiplicationByNamedVariable() {
        val expr = Expression.parse("2d", knownVariables = setOf("d"))
        assertEquals(6.0, expr.eval(variables = mapOf("d" to Quantity.scalar(3.0))))
    }

    @Test
    fun unknownBareSymbolStillFailsWithoutKnownVariables() {
        assertFailsWith<ExpressionError> { Expression.parse("y").eval() }
        assertFailsWith<ExpressionError> { Expression.parse("d+1").eval() }
    }

    @Test
    fun knownVariableMissingAtEvalTimeFailsAsExpressionError() {
        val expr = Expression.parse("d+1", knownVariables = setOf("d"))
        assertFailsWith<ExpressionError> { expr.eval() }
    }

    @Test
    fun variableNamesAreCaseInsensitive() {
        val expr = Expression.parse("D+1", knownVariables = setOf("d"))
        assertEquals(4.0, expr.eval(variables = mapOf("d" to Quantity.scalar(3.0))))
    }

    @Test
    fun reservedNamesCannotBeVariables() {
        for (name in listOf("theta", "ans", "pi", "e", "tau", "phi", "sin", "log", "km")) {
            assertFalse(Expression.isVariableNameAvailable(name), name)
        }
        assertTrue(Expression.isVariableNameAvailable("d"))
        assertTrue(Expression.isVariableNameAvailable("radius"))
        assertFalse(Expression.isVariableNameAvailable("2d"))
        assertFalse(Expression.isVariableNameAvailable(""))
    }

    @Test
    fun prohibitedSingleLettersMatchTheEnginesReservedSymbols() {
        // Derived from the engine itself: `e` (Euler), `x`/`t` (free
        // variable) in the parser, plus every single-letter token/alias in
        // UnitRegistry.parseTokens — a/A ampere, b/B byte, c/C coulomb and
        // Celsius alias, f/F farad, g gram, h hour, j/J joule, k/K kelvin,
        // l/L litre, m metre, n/N newton, s second, v/V volt, w/W watt.
        val expected =
            setOf("a", "b", "c", "e", "f", "g", "h", "j", "k", "l", "m", "n", "s", "t", "v", "w", "x")
        assertEquals(expected, Expression.prohibitedSingleLetterVariableNames)
        for (name in expected) {
            assertFalse(Expression.isVariableNameAvailable(name), name)
            assertFalse(name in Expression.assignableVariableNames, name)
        }
        // Case-insensitive: an uppercase spelling of a unit is prohibited too.
        for (name in listOf("A", "B", "C", "F", "J", "K", "L", "M", "N", "V", "W", "X", "E")) {
            assertFalse(Expression.isVariableNameAvailable(name), name)
        }
    }

    @Test
    fun allowedSingleLettersCanBeVariables() {
        for (name in listOf("d", "i", "o", "p", "q", "r", "u", "y", "z")) {
            assertTrue(Expression.isVariableNameAvailable(name), name)
        }
        assertEquals(
            listOf("d", "i", "o", "p", "q", "r", "u", "y", "z"),
            Expression.assignableVariableNames,
        )
        assertTrue(Expression.assignableVariableNames.all { Expression.isVariableNameAvailable(it) })
    }

    @Test
    fun xStaysTheFreeVariableEvenWhenPassedAsAKnownVariable() {
        // Prohibited letters are filtered out of the known set at parse
        // time, so `x` can never be shadowed by a variable.
        val expr = Expression.parse("x*2", knownVariables = setOf("x"))
        assertEquals(8.0, expr.eval(variable = 4.0, variables = mapOf("x" to Quantity.scalar(3.0))))
        assertEquals(8.0, Expression.parse("x*2").eval(variable = 4.0))
    }

    @Test
    fun unitSpellingStaysAUnitEvenWhenPassedAsAKnownVariable() {
        // `g` is gram and `m` is metre, whatever the caller passes.
        val asUnit = Expression.parse("2g", knownVariables = setOf("g"))
        assertEquals(0.002, asUnit.evalQuantity(variables = mapOf("g" to Quantity.scalar(5.0))).baseValue, 1e-12)
        assertEquals(2.0, Expression.parse("2m", knownVariables = setOf("m")).evalQuantity().baseValue, 1e-12)
        // An allowed letter still wins as a variable: `2d` with d = 5 is 10.
        val asVariable = Expression.parse("2d", knownVariables = setOf("d"))
        assertEquals(10.0, asVariable.eval(variables = mapOf("d" to Quantity.scalar(5.0))))
    }
}
