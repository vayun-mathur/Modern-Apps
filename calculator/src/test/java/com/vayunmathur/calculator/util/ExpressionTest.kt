package com.vayunmathur.calculator.util

import com.vayunmathur.calculator.domain.AngleMode
import com.vayunmathur.calculator.domain.Expression
import com.vayunmathur.calculator.domain.ExpressionError
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail

class ExpressionTest {
    private fun eval(
        src: String,
        x: Double = 0.0,
        angle: AngleMode = AngleMode.RADIANS,
        ans: Double = 0.0,
    ): Double = Expression.parse(src).eval(x, angle, ans)

    private fun assertClose(
        expected: Double,
        actual: Double,
        tolerance: Double = 1e-9,
    ) {
        assertTrue(
            kotlin.math.abs(expected - actual) <= tolerance,
            "expected $expected but was $actual",
        )
    }

    /** Runs every row, then fails once with all failing row labels. */
    private fun runRows(rows: List<Pair<String, () -> Unit>>) {
        val failures = mutableListOf<String>()
        for ((label, check) in rows) {
            try {
                check()
            } catch (e: AssertionError) {
                failures += "$label: ${e.message}"
            }
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }

    // ---- table-driven exact evaluations ----

    @Test
    fun exactEvaluations() =
        runRows(
            listOf(
                "multiplication binds tighter: 2 + 3 * 4" to { assertEquals(14.0, eval("2 + 3 * 4")) },
                "parentheses override precedence: (2 + 3) * 4" to { assertEquals(20.0, eval("(2 + 3) * 4")) },
                // A right-associative fold would give 2 - (3 - 4) = 3.
                "subtraction is left-associative: 2 - 3 - 4" to { assertEquals(-5.0, eval("2 - 3 - 4")) },
                "division is left-associative: 16 / 4 / 2" to { assertEquals(2.0, eval("16 / 4 / 2")) },
                // Left-associative would be (2^3)^2 = 64.
                "exponentiation is right-associative: 2^3^2" to { assertEquals(512.0, eval("2^3^2")) },
                // Documented in parsePower: -x^2 means -(x^2).
                "unary minus applies to the power: -3^2" to { assertEquals(-9.0, eval("-3^2")) },
                "parenthesised negative base: (-3)^2" to { assertEquals(9.0, eval("(-3)^2")) },
                "repeated unary: --5" to { assertEquals(5.0, eval("--5")) },
                "repeated unary: ---5" to { assertEquals(-5.0, eval("---5")) },
                "repeated unary: +5" to { assertEquals(5.0, eval("+5")) },
                "implicit multiplication by variable: 2x at x=3" to { assertEquals(6.0, eval("2x", x = 3.0)) },
                "implicit multiplication by group: 2(x+1) at x=3" to { assertEquals(8.0, eval("2(x+1)", x = 3.0)) },
                "implicit multiplication by groups: 3(2)(2)" to { assertEquals(12.0, eval("3(2)(2)")) },
                // 1 + 2x with x=3 is 1 + 6, not (1+2)*3.
                "implicit multiplication does not outrank precedence: 1 + 2x at x=3" to {
                    assertEquals(7.0, eval("1 + 2x", x = 3.0))
                },
                // Only a unit binds to the divisor's number (see UnitsTest); a variable
                // or group after a division remains a term-level implicit factor.
                "division by variable stays left-to-right: 1/2x at x=4" to { assertEquals(2.0, eval("1/2x", x = 4.0)) },
                "division by group stays left-to-right: 6/2(1+2)" to { assertEquals(9.0, eval("6/2(1+2)")) },
                "scientific notation uppercase: 1.5E3" to { assertEquals(1500.0, eval("1.5E3")) },
                "scientific notation uppercase negative: 1.5E-3" to { assertEquals(0.0015, eval("1.5E-3")) },
                "leading decimal point: .5" to { assertEquals(0.5, eval(".5")) },
                "whitespace is ignored" to { assertEquals(7.0, eval("  1   +   2 * 3  ")) },
                "ans is supplied at eval time: ans + 1 at ans=20" to {
                    assertEquals(
                        21.0,
                        eval("ans + 1", ans = 20.0),
                    )
                },
                "variable spelling 'x'" to { assertEquals(4.0, eval("x", x = 4.0)) },
                "variable spelling 't'" to { assertEquals(4.0, eval("t", x = 4.0)) },
                "variable spelling 'theta'" to { assertEquals(4.0, eval("theta", x = 4.0)) },
                "variable spelling 'θ'" to { assertEquals(4.0, eval("θ", x = 4.0)) },
                "factorial: 0!" to { assertEquals(1.0, eval("0!")) },
                "factorial: 5!" to { assertEquals(120.0, eval("5!")) },
                "factorial: 10!" to { assertEquals(3628800.0, eval("10!")) },
                "max variable arity: max(1,9,4)" to { assertEquals(9.0, eval("max(1,9,4)")) },
                "min variable arity: min(1,9,4)" to { assertEquals(1.0, eval("min(1,9,4)")) },
                "absolute value: |-5|" to { assertEquals(5.0, eval("|-5|")) },
                "absolute value of variable: |x| at x=-3" to { assertEquals(3.0, eval("|x|", x = -3.0)) },
                "absolute value as factor: 2|-5|" to { assertEquals(10.0, eval("2|-5|")) },
                "gcd(12,18)" to { assertEquals(6.0, eval("gcd(12,18)")) },
                "lcm(12,18)" to { assertEquals(36.0, eval("lcm(12,18)")) },
                "mod(8,3)" to { assertEquals(2.0, eval("mod(8,3)")) },
            ),
        )

    @Test
    fun closeEvaluations() =
        runRows(
            listOf(
                "constant pi" to { assertClose(PI, eval("pi")) },
                "constant π" to { assertClose(PI, eval("π")) },
                "constant tau" to { assertClose(2 * PI, eval("tau")) },
                "constant e" to { assertClose(kotlin.math.E, eval("e")) },
                "constant phi" to { assertClose(1.618033988749, eval("phi"), 1e-9) },
                "implicit multiplication by function: 2sin(0)" to { assertClose(0.0, eval("2sin(0)")) },
                // Lowercase 'e' is Euler's constant, so "2e" is implicit multiplication.
                "lowercase e is Euler's constant: 2e" to { assertClose(2 * kotlin.math.E, eval("2e")) },
                "degree mode: sin(90)" to { assertClose(1.0, eval("sin(90)", angle = AngleMode.DEGREES), 1e-12) },
                "degree mode: asin(1)" to { assertClose(90.0, eval("asin(1)", angle = AngleMode.DEGREES), 1e-12) },
                "degree mode: atan2(1,1)" to {
                    assertClose(
                        45.0,
                        eval("atan2(1,1)", angle = AngleMode.DEGREES),
                        1e-12,
                    )
                },
                "radian mode is the default: sin(pi/2)" to { assertClose(1.0, eval("sin(pi/2)"), 1e-12) },
                // base 10 by default
                "log(100)" to { assertClose(2.0, eval("log(100)"), 1e-12) },
                // log base 2 of 8
                "log(2,8)" to { assertClose(3.0, eval("log(2,8)"), 1e-12) },
                "ncr(5,2)" to { assertClose(10.0, eval("ncr(5,2)"), 1e-9) },
                "npr(5,2)" to { assertClose(20.0, eval("npr(5,2)"), 1e-9) },
                "root(3,27)" to { assertClose(3.0, eval("root(3,27)"), 1e-12) },
            ),
        )

    @Test
    fun rejectedInputs() =
        runRows(
            listOf(
                "unbalanced parenthesis: (1+2" to { assertFailsWith<ExpressionError> { eval("(1+2") } },
                "trailing garbage: 1+2)" to { assertFailsWith<ExpressionError> { eval("1+2)") } },
                "empty input" to { assertFailsWith<ExpressionError> { eval("") } },
                "unknown function: frobnicate(2)" to { assertFailsWith<ExpressionError> { eval("frobnicate(2)") } },
                "unknown bare symbol: y" to { assertFailsWith<ExpressionError> { eval("y") } },
                "dangling operator: 1+" to { assertFailsWith<ExpressionError> { eval("1+") } },
                "wrong arity: gcd(1)" to { assertFailsWith<ExpressionError> { eval("gcd(1)") } },
                "wrong arity: sin(1,2)" to { assertFailsWith<ExpressionError> { eval("sin(1,2)") } },
                "unterminated bar: |5" to { assertFailsWith<ExpressionError> { eval("|5") } },
            ),
        )

    // ---- kept named: regressions, self-comparisons and stateful cases ----

    @Test
    fun fractionalExponentsWorkForDimensionlessBases() {
        // Regression: Quantity.pow required an integer exponent for every base,
        // so plain `4^0.5` threw "Cannot raise a unit to a non-integer power"
        // and the calculator preview/evaluate silently did nothing.
        assertClose(2.0, eval("4^0.5"), 1e-12)
        assertClose(kotlin.math.sqrt(2.0), eval("2^0.5"), 1e-12)
        assertClose(2.0, eval("8^(1/3)"), 1e-9)
        assertClose(0.5, eval("2^-1"), 1e-12)
        // A negative base with a fractional exponent has no real result.
        assertTrue(eval("(-8)^(1/3)").isNaN())
    }

    @Test
    fun trailingEIsNotSwallowedAsAnExponent() {
        // parseNumber rewinds when 'E' is not followed by digits, so "2E" is not the
        // half-parsed number 2e0 — the E falls through to parseIdentifier, which
        // lowercases, making this implicit multiplication by Euler's constant.
        assertClose(2 * kotlin.math.E, eval("2E"))
    }

    @Test
    fun aParsedExpressionCanBeEvaluatedRepeatedlyWithDifferentValues() {
        val expr = Expression.parse("x^2")
        assertEquals(0.0, expr.eval(0.0))
        assertEquals(4.0, expr.eval(2.0))
        assertEquals(9.0, expr.eval(3.0))
    }

    @Test
    fun hyperbolicFunctionsIgnoreAngleMode() {
        // sinh takes a real, not an angle, so degrees must not scale it.
        assertEquals(eval("sinh(1)"), eval("sinh(1)", angle = AngleMode.DEGREES))
    }

    @Test
    fun factorialOfNegativeIntegersIsNaNBecauseGammaHasPolesThere() {
        assertTrue(eval("(-1)!").isNaN())
    }

    @Test
    fun factorialOfNonIntegersGoesThroughGamma() {
        // (1/2)! = sqrt(pi)/2
        assertClose(kotlin.math.sqrt(PI) / 2, eval("0.5!"), 1e-9)
    }

    @Test
    fun oddRootOfNegativeIsReal() {
        // root(3, -8) is -2 (matching cbrt(-8)); pow(1/3) alone gives NaN.
        assertClose(-2.0, eval("root(3,-8)"), 1e-9)
        assertClose(-2.0, eval("cbrt(-8)"), 1e-9)
        assertClose(2.0, eval("root(5,32)"), 1e-9)
        // Even roots of negatives have no real value.
        assertTrue(eval("root(2,-4)").isNaN())
    }

    @Test
    fun emptyMaxAndMinAreExpressionErrorsNotCrashes() {
        // a.max()/a.min() on an empty list throw NoSuchElementException, which
        // callers (preview, graph sampling, widget) do not catch — they only
        // handle ExpressionError. Empty varargs must fail the same way as
        // every other arity error.
        assertFailsWith<ExpressionError> { eval("max()") }
        assertFailsWith<ExpressionError> { eval("min()") }
    }

    // ---- IEEE edge cases that must not throw ----

    @Test
    fun divisionByZeroFollowsIeeeRatherThanThrowing() {
        assertEquals(Double.POSITIVE_INFINITY, eval("1/0"))
        assertTrue(eval("0/0").isNaN())
    }

    @Test
    fun sqrtOfNegativeIsNaN() {
        assertTrue(eval("sqrt(-1)").isNaN())
    }
}
