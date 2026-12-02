package com.vayunmathur.calculator.intents

import com.vayunmathur.calculator.network.CurrencyRatesDto
import com.vayunmathur.library.intents.calculator.ConvertUnitQuery
import com.vayunmathur.library.intents.calculator.EvaluateQuery
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Contract tests for the assistant intents: caps enforced, results correct. */
class CalculatorContractTest {
    private fun evaluate(expression: String) = CalculatorContract.evaluate(EvaluateQuery(expression))

    private fun convert(
        value: Double,
        from: String,
        to: String,
        rates: CurrencyRatesDto? = null,
    ) = CalculatorContract.convert(ConvertUnitQuery(value, from, to), rates)

    private fun assertClose(
        expected: Double,
        actual: Double?,
        tolerance: Double = 1e-9,
    ) {
        assertNotNull(actual)
        assertTrue(abs(expected - actual) <= tolerance, "expected $expected but was $actual")
    }

    // ---- evaluate: correct results ----

    @Test
    fun evaluatesArithmeticWithPrecedence() {
        val result = evaluate("2+3*4")
        assertNull(result.error)
        assertEquals("14", result.result)
    }

    @Test
    fun evaluatesFunctionsAndFractions() {
        assertEquals("4", evaluate("sqrt(16)").result)
        assertEquals("0.333333333333", evaluate("1/3").result)
    }

    @Test
    fun evaluatesUnitExpressionsIntoTheBaseUnit() {
        val result = evaluate("5km+2mi")
        assertNull(result.error)
        assertEquals("8218.688\u202Fm", result.result)
    }

    // ---- evaluate: caps and validation ----

    @Test
    fun rejectsBlankAndInvalidExpressions() {
        assertNotNull(evaluate("").error)
        assertNotNull(evaluate("   ").error)
        val invalid = evaluate("2+")
        assertNotNull(invalid.error)
        assertEquals("", invalid.result)
    }

    @Test
    fun expressionCapIs200Chars() {
        val atCap = "1+".repeat(99) + "11" // 200 chars, sums to 110
        assertEquals(200, atCap.length)
        assertEquals("110", evaluate(atCap).result)

        val overCap = atCap + "1"
        val result = evaluate(overCap)
        assertNotNull(result.error)
        assertTrue(result.error!!.contains("too long"), result.error!!)
    }

    @Test
    fun errorsAreCappedAt100Chars() {
        val result = evaluate("a".repeat(150)) // unknown symbol, long name
        assertNotNull(result.error)
        assertTrue(result.error!!.length <= CalculatorContract.MAX_RESULT_CHARS)
    }

    // ---- convert: correct results ----

    @Test
    fun convertsLength() {
        val result = convert(5.0, "km", "mi")
        assertNull(result.error)
        assertClose(3.106855961, result.result, tolerance = 1e-9)
        assertEquals("mi", result.unit)
        assertClose(0.621371192, result.rate, tolerance = 1e-9)
        assertNull(result.asOfMillis)
    }

    @Test
    fun convertsTemperatureAffinely() {
        assertClose(212.0, convert(100.0, "degC", "degF").result)
        assertClose(0.0, convert(32.0, "degF", "degC").result)
    }

    @Test
    fun convertsDataAndAngle() {
        assertClose(1024.0, convert(1.0, "KiB", "B").result)
        assertClose(57.29577951308232, convert(1.0, "rad", "deg").result)
    }

    @Test
    fun convertsCurrencyFromSuppliedRates() {
        val rates = CurrencyRatesDto(base = "USD", updated = 42L, rates = mapOf("USD" to 1.0, "EUR" to 0.9))
        val result = convert(100.0, "USD", "EUR", rates)
        assertNull(result.error)
        assertClose(90.0, result.result)
        assertEquals("EUR", result.unit)
        assertEquals(42L, result.asOfMillis)
    }

    // ---- convert: validation ----

    @Test
    fun rejectsCrossDimensionAndUnknownUnits() {
        assertNotNull(convert(1.0, "km", "kg").error)
        assertNotNull(convert(1.0, "km", "furlong").error)
        assertNotNull(convert(1.0, "USD", "EUR").error) // no rates supplied
    }

    @Test
    fun rejectsNonFiniteValues() {
        assertNotNull(convert(Double.NaN, "km", "mi").error)
        assertNotNull(convert(Double.POSITIVE_INFINITY, "km", "mi").error)
    }

    @Test
    fun staticUnitLookupSkipsCurrency() {
        assertTrue(CalculatorContract.isStaticUnit("km"))
        assertTrue(CalculatorContract.isStaticUnit("degC"))
        assertTrue(!CalculatorContract.isStaticUnit("USD"))
    }
}
