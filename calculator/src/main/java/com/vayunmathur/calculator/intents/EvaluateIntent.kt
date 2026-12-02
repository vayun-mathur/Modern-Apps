package com.vayunmathur.calculator.intents

import com.vayunmathur.library.intents.calculator.EvaluateQuery
import com.vayunmathur.library.intents.calculator.EvaluateResultData
import com.vayunmathur.library.util.AssistantIntent
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer

/**
 * Lets another app (e.g. OpenAssistant) evaluate a math expression with the
 * calculator's expression engine. No UI — the activity finishes immediately
 * as dictated by the [AssistantIntent] base class.
 */
@OptIn(InternalSerializationApi::class)
class EvaluateIntent :
    AssistantIntent<EvaluateQuery, EvaluateResultData>(
        serializer<EvaluateQuery>(),
        serializer<EvaluateResultData>(),
    ) {
    override suspend fun performCalculation(input: EvaluateQuery): EvaluateResultData =
        CalculatorContract.evaluate(input)
}
