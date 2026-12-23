package com.vayunmathur.calculator.data

import android.content.Context
import com.vayunmathur.calculator.network.CurrencyRatesDto
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

/**
 * Preferences owner for `:calculator`.
 *
 * All persisted calculator settings go through this class, which wraps the
 * shared [DataStoreUtils] instance (configured with a
 * `ReplaceFileCorruptionHandler` that recovers to empty preferences on disk
 * corruption) and exposes non-throwing helpers with documented defaults.
 */
class CalculatorPrefs(
    context: Context,
) {
    private val dataStore = DataStoreUtils.getInstance(context)

    /** Cached snapshot of whether the full scientific/advanced keypad is expanded (default false = Simple Mode). */
    fun getScientificExpanded(): Boolean = dataStore.getBoolean(KEY_SCIENTIFIC_EXPANDED, false)

    /** Suspend read of whether the full scientific/advanced keypad is expanded; defaults to false (Simple Mode). */
    suspend fun getScientificExpandedAwait(): Boolean =
        safeRead("read keypad mode") {
            dataStore.getBooleanAwait(KEY_SCIENTIFIC_EXPANDED, false)
        } ?: false

    /** Persist whether the full scientific/advanced keypad is expanded; logs and recovers on I/O failure. */
    suspend fun setScientificExpanded(expanded: Boolean) {
        safeWrite("persist keypad mode") {
            dataStore.setBoolean(KEY_SCIENTIFIC_EXPANDED, expanded)
        }
    }

    /** Cached snapshot of the last unit-converter pair for [categoryName], or null when unset. */
    fun getRememberedUnits(categoryName: String): Pair<String, String>? {
        val from = dataStore.getString(unitsFromKey(categoryName)) ?: return null
        val to = dataStore.getString(unitsToKey(categoryName)) ?: return null
        return from to to
    }

    /** Suspend read of the last selected converter category name, or null on unset/error. */
    suspend fun getSelectedCategoryAwait(): String? =
        safeRead("read selected category") {
            dataStore.getStringAwait(KEY_UNITS_CATEGORY)
        }

    /** Suspend read of the last selected "from" unit token in [categoryName], or null on unset/error. */
    suspend fun getFromUnitAwait(categoryName: String): String? =
        safeRead("read from unit for $categoryName") {
            dataStore.getStringAwait(unitsFromKey(categoryName))
        }

    /** Suspend read of the last selected "to" unit token in [categoryName], or null on unset/error. */
    suspend fun getToUnitAwait(categoryName: String): String? =
        safeRead("read to unit for $categoryName") {
            dataStore.getStringAwait(unitsToKey(categoryName))
        }

    /** Persist the selected unit-converter category name; logs and recovers on I/O failure. */
    suspend fun setSelectedCategory(categoryName: String) {
        safeWrite("persist selected category") {
            dataStore.setString(KEY_UNITS_CATEGORY, categoryName)
        }
    }

    /** Persist the selected from/to unit tokens for [categoryName]; logs and recovers on I/O failure. */
    suspend fun setUnitsForCategory(
        categoryName: String,
        fromToken: String,
        toToken: String,
    ) {
        safeWrite("persist units for $categoryName") {
            dataStore.setString(unitsFromKey(categoryName), fromToken)
            dataStore.setString(unitsToKey(categoryName), toToken)
        }
    }

    /** Suspend read of the last persisted currency-rate snapshot for offline fallback, or null on unset/corrupt. */
    suspend fun getCachedCurrencyRatesAwait(): CurrencyRatesDto? =
        safeRead("read cached currency rates") {
            val raw = dataStore.getStringAwait(KEY_CURRENCY_RATES_CACHE) ?: return@safeRead null
            decodeCurrencyRates(raw)
        }

    /** Persist the latest fetched currency rates for offline fallback; logs and recovers on I/O failure. */
    suspend fun setCachedCurrencyRates(dto: CurrencyRatesDto) {
        safeWrite("persist cached currency rates") {
            dataStore.setString(KEY_CURRENCY_RATES_CACHE, encodeCurrencyRates(dto))
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun <T> safeRead(
        action: String,
        block: suspend () -> T?,
    ): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            Log.error(TAG, "Failed to $action", expected)
            null
        }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun safeWrite(
        action: String,
        block: suspend () -> Unit,
    ) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            Log.error(TAG, "Failed to $action", expected)
        }
    }

    /** Stable preference keys shared between the app and the units home-screen widget. */
    companion object {
        private const val TAG = "CalculatorPrefs"
        private val json =
            Json {
                ignoreUnknownKeys = true
                isLenient = true
            }

        const val KEY_UNITS_CATEGORY = "calculator_units_category"
        const val KEY_CURRENCY_RATES_CACHE = "calculator_currency_rates_cache"
        const val KEY_SCIENTIFIC_EXPANDED = "calculator_scientific_expanded"

        fun unitsFromKey(categoryName: String) = "calculator_units_from_$categoryName"

        fun unitsToKey(categoryName: String) = "calculator_units_to_$categoryName"

        /** Serialize a currency-rate snapshot for offline persistence. */
        internal fun encodeCurrencyRates(dto: CurrencyRatesDto): String = json.encodeToString(dto)

        /** Non-throwing JSON decode for persisted currency snapshots; returns null on malformed payloads. */
        internal fun decodeCurrencyRates(raw: String): CurrencyRatesDto? =
            runCatching { json.decodeFromString<CurrencyRatesDto>(raw) }
                .onFailure { Log.error(TAG, "Failed to decode cached currency rates", it) }
                .getOrNull()
    }
}
