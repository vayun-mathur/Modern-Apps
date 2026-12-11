package com.vayunmathur.calculator.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CalculatorBugFixRegressionTest {
    @Test
    fun `deeply nested parentheses throw ExpressionError instead of StackOverflowError`() {
        val deep = "(".repeat(400) + "1" + ")".repeat(400)
        assertFailsWith<ExpressionError> { Expression.parse(deep) }
    }

    @Test
    fun `gamma at non-positive integers returns NaN instead of finite garbage`() {
        assertTrue(Expression.parse("gamma(0)").eval().isNaN())
        assertTrue(Expression.parse("gamma(-1)").eval().isNaN())
        assertTrue(Expression.parse("gamma(-5)").eval().isNaN())
    }

    @Test
    fun `nCr and nPr compute without intermediate factorial overflow`() {
        assertEquals(19900.0, Expression.parse("nCr(200, 2)").eval(), 1e-6)
        assertEquals(200.0, Expression.parse("nPr(200, 1)").eval(), 1e-6)
        assertEquals(0.0, Expression.parse("nCr(5, 6)").eval(), 1e-9)
    }

    @Test
    fun `gcd rejects non-finite and oversized inputs instead of saturating to Long MAX_VALUE`() {
        assertTrue(Expression.parse("gcd(1/0, 5)").eval().isNaN())
        assertTrue(Expression.parse("gcd(0/0, 5)").eval().isNaN())
        assertTrue(Expression.parse("gcd(1E30, 5)").eval().isNaN())
        assertEquals(6.0, Expression.parse("gcd(12, 18)").eval(), 1e-9)
    }

    @Test
    fun `formatInstant renders NaN and Infinity as Undefined and infinity instead of epoch 0`() {
        assertEquals("Undefined", formatInstant(Double.NaN))
        assertEquals("Undefined", formatInstant(Double.NaN, useToken = true))
        assertEquals("∞", formatInstant(Double.POSITIVE_INFINITY))
    }

    @Test
    fun `unit exponent rejects Infinity and unaryMinus or abs reject dates`() {
        assertFailsWith<ExpressionError> { Expression.parse("(2m)^(1/0)").evalQuantity() }
        assertFailsWith<ExpressionError> { Expression.parse("(2m)^1000").evalQuantity() }
        assertFailsWith<ExpressionError> { Expression.parse("-#1700000000").evalQuantity() }
        assertFailsWith<ExpressionError> { Expression.parse("|#1700000000|").evalQuantity() }
    }

    @Test
    fun `PolarScan creates separate runs across discontinuities instead of mutating stale list`() {
        // r = sqrt(cos(theta)) is NaN on (pi/2, 3pi/2), producing at least two separate runs.
        val expr = Expression.parse("sqrt(cos(theta))")
        val sampled =
            GraphAnalysis.sample(
                id = 1L,
                expr = expr,
                polar = true,
                angle = AngleMode.RADIANS,
                xMin = -2.0,
                xMax = 2.0,
                yMin = -2.0,
                yMax = 2.0,
                columns = 400,
            )
        assertTrue(sampled.runs.size >= 2, "expected multiple runs across NaN gap, got ${sampled.runs.size}")
    }
}
