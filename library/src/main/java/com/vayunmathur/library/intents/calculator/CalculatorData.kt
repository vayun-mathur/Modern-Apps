package com.vayunmathur.library.intents.calculator

import kotlinx.serialization.Serializable

/** Cross-app payload for the Calculator app's `EvaluateIntent`. */
@Serializable
data class EvaluateQuery(val expression: String)

/**
 * Result of evaluating an expression in the Calculator app: one formatted
 * scalar (with its unit, when the expression carried one). Exactly one of
 * [result] / [error] is meaningful: [error] is non-null on failure.
 */
@Serializable
data class EvaluateResultData(val result: String = "", val error: String? = null)

/** Cross-app payload for the Calculator app's `ConvertUnitIntent`. Unit ids are
 * `UnitRegistry` tokens (or currency codes such as `USD`). */
@Serializable
data class ConvertUnitQuery(val value: Double, val fromUnit: String, val toUnit: String)

/**
 * Result of a unit conversion in the Calculator app. [result] is the converted
 * magnitude in [unit] (the target unit's display symbol); [rate] is the
 * multiplier from one source unit to the target unit. [asOfMillis] carries the
 * rate timestamp for currency conversions. [error] is non-null on failure.
 */
@Serializable
data class ConvertUnitResultData(
    val result: Double? = null,
    val unit: String = "",
    val rate: Double? = null,
    val asOfMillis: Long? = null,
    val error: String? = null,
)
