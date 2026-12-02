package com.vayunmathur.calculator.intents

import com.vayunmathur.calculator.domain.Expression
import com.vayunmathur.calculator.domain.ExpressionError
import com.vayunmathur.calculator.domain.UnitDef
import com.vayunmathur.calculator.domain.UnitRegistry
import com.vayunmathur.calculator.domain.formatQuantity
import com.vayunmathur.calculator.network.CurrencyRatesDto
import com.vayunmathur.library.intents.calculator.ConvertUnitQuery
import com.vayunmathur.library.intents.calculator.ConvertUnitResultData
import com.vayunmathur.library.intents.calculator.EvaluateQuery
import com.vayunmathur.library.intents.calculator.EvaluateResultData

/**
 * Validated contracts behind the Calculator app's assistant intents. All
 * computation reuses the app's existing engines — [Expression] for evaluation
 * and [UnitRegistry] (+ the live currency category) for conversion — and all
 * caps are enforced here, provider-side, before any result crosses the wire.
 */
object CalculatorContract {
    /** Longest expression [evaluate] accepts, in characters. */
    const val MAX_EXPRESSION_CHARS = 200

    /** Longest result or error string returned to the caller, in characters. */
    const val MAX_RESULT_CHARS = 100

    /** Every non-currency unit by token, alias and symbol (converter ids). */
    private val staticUnits: Map<String, UnitDef> by lazy {
        buildMap {
            for (category in UnitRegistry.categories) {
                for (unit in category.units) {
                    putIfAbsent(unit.token, unit)
                    for (alias in unit.aliases) putIfAbsent(alias, unit)
                    putIfAbsent(unit.symbol, unit)
                }
            }
        }
    }

    /** Whether [id] resolves without live currency rates. */
    fun isStaticUnit(id: String): Boolean = id.trim() in staticUnits

    /**
     * Evaluate [query]'s expression with the app's [Expression] engine
     * (radians, no previous answer) and format the single scalar result the
     * same way the calculator UI does.
     */
    fun evaluate(query: EvaluateQuery): EvaluateResultData {
        val expression = query.expression.trim()
        if (expression.isEmpty()) return error("expression is blank")
        if (expression.length > MAX_EXPRESSION_CHARS) {
            return error("expression too long: ${expression.length} chars (max $MAX_EXPRESSION_CHARS)")
        }
        return try {
            val quantity = Expression.parse(expression).evalQuantity()
            val unit =
                if (quantity.isDimensionless || quantity.instant) {
                    null
                } else {
                    UnitRegistry.defaultUnitFor(quantity.dimension)
                }
            EvaluateResultData(result = formatQuantity(quantity, unit).take(MAX_RESULT_CHARS))
        } catch (e: ExpressionError) {
            error(e.message ?: "invalid expression")
        }
    }

    /**
     * Convert [query]'s value between registry units. Currency codes resolve
     * through [currency] (the app's live rates); pass null when both units are
     * static. Cross-dimension and unknown-unit requests fail with a typed
     * error rather than a made-up number.
     */
    fun convert(
        query: ConvertUnitQuery,
        currency: CurrencyRatesDto?,
    ): ConvertUnitResultData {
        if (!query.value.isFinite()) return convertError("value must be a finite number")
        val currencyUnits = currency?.let { UnitRegistry.currencyCategory(it.rates)?.units }.orEmpty()
        val from =
            resolve(query.fromUnit, currencyUnits)
                ?: return convertError("unknown unit '${query.fromUnit.trim()}'")
        val to =
            resolve(query.toUnit, currencyUnits)
                ?: return convertError("unknown unit '${query.toUnit.trim()}'")
        if (from.dimension != to.dimension) {
            return convertError("cannot convert '${from.token}' to '${to.token}': different dimensions")
        }
        val result = to.fromBase(from.toBase(query.value))
        if (!result.isFinite()) return convertError("conversion result is not finite")
        val isCurrency = currencyUnits.isNotEmpty() && (from in currencyUnits || to in currencyUnits)
        return ConvertUnitResultData(
            result = result,
            unit = to.symbol,
            rate = to.fromBase(from.toBase(1.0)).takeIf { it.isFinite() },
            asOfMillis = if (isCurrency) currency?.updated?.takeIf { it > 0 } else null,
        )
    }

    private fun resolve(
        id: String,
        currencyUnits: List<UnitDef>,
    ): UnitDef? {
        val key = id.trim()
        staticUnits[key]?.let { return it }
        return currencyUnits.firstOrNull { it.token == key.uppercase() }
    }

    private fun error(message: String) = EvaluateResultData(error = message.take(MAX_RESULT_CHARS))

    private fun convertError(message: String) = ConvertUnitResultData(error = message.take(MAX_RESULT_CHARS))
}
