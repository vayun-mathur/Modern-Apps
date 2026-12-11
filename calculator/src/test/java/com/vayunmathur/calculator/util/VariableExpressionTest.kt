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
    fun variableNamesAreLowercaseOnly() {
        // Uppercase letters are unit symbols, never variables: `D` is not
        // the variable `d`, even when `d` is assigned.
        assertFailsWith<ExpressionError> { Expression.parse("D+1", knownVariables = setOf("d")) }
        assertFalse(Expression.isVariableNameAvailable("D"))
        assertFalse(Expression.isVariableNameAvailable("A"))
        assertFalse(Expression.isVariableNameAvailable("Radius"))
        // An exactly lowercase spelling still resolves.
        val expr = Expression.parse("d+1", knownVariables = setOf("d"))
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
        // Case-sensitive reading of the engine itself: `e` (Euler), `x`/`t`
        // (free variable) in the parser, plus every single-letter token/alias
        // in UnitRegistry.parseTokens whose exact spelling is lowercase —
        // c (Celsius alias), g (gram), h (hour), k (kelvin alias), l (litre
        // alias), m (metre), s (second). Pin the exact set so a table change
        // is a deliberate test change.
        val expected = setOf("c", "e", "g", "h", "k", "l", "m", "s", "t", "x")
        assertEquals(expected, Expression.prohibitedSingleLetterVariableNames)
        // The pinned set matches a case-sensitive derivation from the table.
        val derived =
            buildSet {
                add("e")
                add("t")
                add("x")
                for (key in com.vayunmathur.calculator.domain.UnitRegistry.parseTokens.keys) {
                    if (key.length == 1 && key[0] in 'a'..'z') add(key)
                }
            }
        assertEquals(expected, derived)
        for (name in expected) {
            assertFalse(Expression.isVariableNameAvailable(name), name)
            assertFalse(name in Expression.assignableVariableNames, name)
        }
        // Per-letter table over a-z: assignable is exactly a-z minus the
        // prohibited set, and every uppercase spelling is unavailable as a
        // variable (uppercase is a unit symbol, never a variable).
        for (letter in 'a'..'z') {
            val lower = letter.toString()
            assertEquals(lower !in expected, Expression.isVariableNameAvailable(lower), lower)
            assertEquals(lower !in expected, lower in Expression.assignableVariableNames, lower)
            assertFalse(Expression.isVariableNameAvailable(letter.uppercaseChar().toString()), lower)
        }
    }

    @Test
    fun capitalOnlyUnitLettersAreAssignableInLowercase() {
        // Only capital reserved form: A ampere, B byte, F farad, J joule,
        // N newton, V volt, W watt. Their lowercase letters assign + read back.
        for (name in listOf("a", "b", "f", "j", "n", "v", "w")) {
            assertTrue(Expression.isVariableNameAvailable(name), name)
            val expr = Expression.parse("$name*2", knownVariables = setOf(name))
            assertEquals(10.0, expr.eval(variables = mapOf(name to Quantity.scalar(5.0))), name)
        }
    }

    @Test
    fun uppercaseSpellingsStillParseAsUnitsNotVariables() {
        // Even with the lowercase variable assigned, a capital letter is
        // its unit: `2A` is two amperes, not 2*a.
        fun base(
            src: String,
            name: String,
        ) = Expression
            .parse(src, knownVariables = setOf(name))
            .evalQuantity(variables = mapOf(name to Quantity.scalar(5.0)))
            .baseValue
        assertEquals(2.0, base("2A", "a"), 1e-12)
        assertEquals(2.0, base("2V", "v"), 1e-12)
        assertEquals(2.0, base("2W", "w"), 1e-12)
        assertEquals(2.0, base("2J", "j"), 1e-12)
        assertEquals(2.0, base("2F", "f"), 1e-12)
        assertEquals(2.0, base("2N", "n"), 1e-12)
        // Byte is 8 bits: `2B` is 16 in base units, not 2*b.
        assertEquals(16.0, base("2B", "b"), 1e-12)
        // `M` has no single-letter token in the table, so `2M` is neither
        // the variable `m` nor a unit: it fails instead of being eaten as
        // 2*m (metre) or as a variable.
        assertFailsWith<ExpressionError> { Expression.parse("2M", knownVariables = setOf("m", "a")) }
    }

    @Test
    fun allowedSingleLettersCanBeVariables() {
        for (name in listOf("a", "b", "d", "f", "i", "j", "n", "o", "p", "q", "r", "u", "v", "w", "y", "z")) {
            assertTrue(Expression.isVariableNameAvailable(name), name)
        }
        assertEquals(
            listOf("a", "b", "d", "f", "i", "j", "n", "o", "p", "q", "r", "u", "v", "w", "y", "z"),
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
