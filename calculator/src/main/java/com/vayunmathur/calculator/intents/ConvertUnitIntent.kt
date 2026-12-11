package com.vayunmathur.calculator.intents

import com.vayunmathur.calculator.network.CurrencyApi
import com.vayunmathur.library.intents.calculator.ConvertUnitQuery
import com.vayunmathur.library.intents.calculator.ConvertUnitResultData
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AssistantIntent
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer

/**
 * Lets another app (e.g. OpenAssistant) convert a value between units from
 * the calculator's unit registry. Currency pairs use the app's one network
 * call (live rates); everything else is computed offline. No UI — the
 * activity finishes immediately as dictated by the [AssistantIntent] base.
 */
@OptIn(InternalSerializationApi::class)
class ConvertUnitIntent :
    AssistantIntent<ConvertUnitQuery, ConvertUnitResultData>(
        serializer<ConvertUnitQuery>(),
        serializer<ConvertUnitResultData>(),
    ) {
    // Broad catch is deliberate: a headless assistant intent must return a
    // payload, never throw, and the rates fetch throws undocumented exceptions.
    @Suppress("TooGenericExceptionCaught")
    override suspend fun performCalculation(input: ConvertUnitQuery): ConvertUnitResultData {
        val needsRates =
            !CalculatorContract.isStaticUnit(input.fromUnit) ||
                !CalculatorContract.isStaticUnit(input.toUnit)
        if (!needsRates) return CalculatorContract.convert(input, currency = null)
        val rates =
            try {
                CurrencyApi.rates()
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                Log.error(TAG, "Failed to fetch live currency rates for convert intent", expected)
                return ConvertUnitResultData(
                    error =
                        "currency rates unavailable: ${expected.message}"
                            .take(CalculatorContract.MAX_RESULT_CHARS),
                )
            }
        return CalculatorContract.convert(input, rates)
    }

    /** Logging tag for [ConvertUnitIntent]. */
    companion object {
        private const val TAG = "ConvertUnitIntent"
    }
}
