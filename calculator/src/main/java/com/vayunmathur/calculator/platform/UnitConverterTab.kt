package com.vayunmathur.calculator.platform

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import com.vayunmathur.calculator.data.CalculatorPrefs
import com.vayunmathur.calculator.domain.CurrencySearch
import com.vayunmathur.calculator.domain.UnitCategory
import com.vayunmathur.calculator.domain.UnitRegistry
import com.vayunmathur.calculator.domain.formatResult
import com.vayunmathur.calculator.network.CurrencyApi
import com.vayunmathur.calculator.network.CurrencyRatesDto
import com.vayunmathur.calculator.widget.UnitsGlanceWidget
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.widgets.updateWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// Stable preference keys delegated to CalculatorPrefs (the single preferences owner).
internal const val KEY_UNITS_CATEGORY = CalculatorPrefs.KEY_UNITS_CATEGORY

internal fun unitsFromKey(categoryName: String) = CalculatorPrefs.unitsFromKey(categoryName)

internal fun unitsToKey(categoryName: String) = CalculatorPrefs.unitsToKey(categoryName)

/**
 * The units-converter tab: category, from/to units, value, and live currency rates.
 *
 * Extracted from [CalculatorViewModel] so the ViewModel stays under detekt's function cap;
 * the ViewModel delegates [UnitConverterActions] to this and exposes [uiState]. Call
 * [start] once the ViewModel's scope is available.
 */
class UnitConverterTab(
    private val application: Application,
    private val savedStateHandle: SavedStateHandle? = null,
    // Test seam: the currency-rate fetch, so unit tests can force the
    // offline path instead of depending on the ambient network being
    // unreachable (on a box with internet the old test's "fails offline"
    // fetch succeeded and no error state ever appeared).
    private val ratesFetcher: suspend () -> CurrencyRatesDto = { CurrencyApi.rates() },
) {
    /** Test-friendly constructor accepting a custom [ratesFetcher] with no saved state or shared disk cache. */
    constructor(
        application: Application,
        ratesFetcher: suspend () -> CurrencyRatesDto,
    ) : this(application, savedStateHandle = null, ratesFetcher = ratesFetcher) {
        cachedRatesReader = { null }
        cachedRatesWriter = {}
    }

    private val clockMillis: () -> Long = { System.currentTimeMillis() }

    private val prefs = CalculatorPrefs(application)
    internal var cachedRatesReader: suspend () -> CurrencyRatesDto? = { prefs.getCachedCurrencyRatesAwait() }
    internal var cachedRatesWriter: suspend (CurrencyRatesDto) -> Unit = { prefs.setCachedCurrencyRates(it) }
    private var scope: CoroutineScope? = null

    var converterCategoryIndex by mutableIntStateOf(0)
        private set
    var converterFromToken by mutableStateOf(UnitRegistry.categories[0].units[0].token)
        private set
    var converterToToken by mutableStateOf(
        UnitRegistry.categories[0]
            .units
            .getOrElse(1) { UnitRegistry.categories[0].units[0] }
            .token,
    )
        private set
    var converterValueText by mutableStateOf("1")
        private set

    // Live currency rates power a "Currency" tab appended after the static categories. The tab
    // is always present (so it stays reachable while loading or after a failure); its units
    // populate once rates are fetched.
    private var currencyCategory by mutableStateOf<UnitCategory?>(null)
    private var currencyLoading by mutableStateOf(false)
    private var currencyError by mutableStateOf<String?>(null)
    private var currencyUpdatedMillis by mutableStateOf<Long?>(null)

    /**
     * The pair last converted in each category, keyed by category name. Mirrors what is persisted
     * so switching tabs never has to touch the (asynchronously hydrated) preference snapshot.
     */
    private val lastUnits = mutableMapOf<String, Pair<String, String>>()

    init {
        restoreFromSavedState()
    }

    /** Static physical-unit categories plus the (possibly still-empty) live Currency tab. */
    private val converterCategories: List<UnitCategory>
        get() = UnitRegistry.categories + (currencyCategory ?: EMPTY_CURRENCY_CATEGORY)

    private val currencyIndex: Int get() = converterCategories.lastIndex

    val uiState: UnitConverterUiState
        get() {
            val categories = converterCategories
            val index = converterCategoryIndex.coerceIn(categories.indices)
            return UnitConverterUiState(
                categories = categories,
                selectedCategoryIndex = index,
                fromToken = converterFromToken,
                toToken = converterToToken,
                inputText = converterValueText,
                outputText = convert(categories[index]),
                currencyLoading = currencyLoading,
                currencyError = currencyError,
                isCurrencyCategory = index == currencyIndex,
                currencyUpdatedMillis = currencyUpdatedMillis,
            )
        }

    /** Bind the ViewModel's scope, then load persisted selection and live rates. */
    fun start(scope: CoroutineScope) {
        this.scope = scope
        loadCurrencyRates()
        restoreConverterSelection()
    }

    private fun convert(category: UnitCategory): String {
        val from = category.units.firstOrNull { it.token == converterFromToken } ?: return ""
        val to = category.units.firstOrNull { it.token == converterToToken } ?: return ""
        val value = converterValueText.trim().toDoubleOrNull() ?: return ""
        return formatResult(to.fromBase(from.toBase(value)))
    }

    fun selectCategory(index: Int) {
        val categories = converterCategories
        if (index !in categories.indices) return
        converterCategoryIndex = index
        savedStateHandle?.set(STATE_CATEGORY_INDEX, index)
        applyRememberedUnits(categories[index])
        scope?.launch { prefs.setSelectedCategory(categories[index].name) }
        refreshUnitsWidget()
    }

    /**
     * Restores the pair the user last converted in [category], falling back to its first two units.
     * A remembered token is dropped if the category no longer offers it, which happens when a
     * currency disappears from the rate list.
     */
    private fun applyRememberedUnits(category: UnitCategory) {
        val units = category.units
        val remembered = rememberedUnits(category.name)
        val defaultFrom = units.getOrNull(0)?.token ?: ""
        val defaultTo = units.getOrElse(1) { units.getOrNull(0) }?.token ?: defaultFrom
        converterFromToken = remembered?.first?.takeIf { token -> units.any { it.token == token } }
            ?: defaultFrom
        converterToToken = remembered?.second?.takeIf { token -> units.any { it.token == token } }
            ?: defaultTo
        savedStateHandle?.set(STATE_FROM_TOKEN, converterFromToken)
        savedStateHandle?.set(STATE_TO_TOKEN, converterToToken)
    }

    private fun rememberedUnits(categoryName: String): Pair<String, String>? {
        lastUnits[categoryName]?.let { return it }
        return prefs.getRememberedUnits(categoryName)?.also { lastUnits[categoryName] = it }
    }

    private fun rememberUnits() {
        val categories = converterCategories
        val name = categories[converterCategoryIndex.coerceIn(categories.indices)].name
        val from = converterFromToken
        val to = converterToToken
        lastUnits[name] = from to to
        savedStateHandle?.set(STATE_FROM_TOKEN, from)
        savedStateHandle?.set(STATE_TO_TOKEN, to)
        scope?.launch { prefs.setUnitsForCategory(name, from, to) }
        refreshUnitsWidget()
    }

    /** The widget reads the same preferences, so it has to be told they moved. */
    private fun refreshUnitsWidget() {
        application.updateWidget(UnitsGlanceWidget::class)
    }

    fun setFrom(token: String) {
        converterFromToken = token
        rememberUnits()
    }

    fun setTo(token: String) {
        converterToToken = token
        rememberUnits()
    }

    fun setConverterInput(text: String) {
        converterValueText = text
        savedStateHandle?.set(STATE_INPUT_TEXT, text)
    }

    fun swapUnits() {
        val categories = converterCategories
        val swappedInput = convert(categories[converterCategoryIndex.coerceIn(categories.indices)])
        val from = converterFromToken
        converterFromToken = converterToToken
        converterToToken = from
        if (swappedInput.toDoubleOrNull() != null) setConverterInput(swappedInput)
        rememberUnits()
    }

    fun retryCurrency() = loadCurrencyRates()

    @Suppress("TooGenericExceptionCaught")
    private fun loadCurrencyRates() {
        if (currencyLoading) return
        currencyLoading = true
        currencyError = null
        scope?.launch {
            if (currencyCategory == null) {
                cachedRatesReader()?.let { cached ->
                    applyCurrencyRates(cached, fallbackToNow = false)
                }
            }
            try {
                val dto = ratesFetcher()
                val updatedMillis = applyCurrencyRates(dto, fallbackToNow = true)
                if (updatedMillis == null) {
                    if (currencyCategory == null) currencyError = "No exchange rates available"
                } else {
                    currencyError = null
                    val cachedDto =
                        if (dto.updated > 0L) dto else dto.copy(updated = updatedMillis / MILLIS_PER_SECOND)
                    cachedRatesWriter(cachedDto)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                Log.error(TAG, "Failed to load live currency rates", expected)
                if (currencyCategory == null) currencyError = "Couldn't load exchange rates"
            } finally {
                currencyLoading = false
            }
        }
    }

    /**
     * Populate [currencyCategory] and [currencyUpdatedMillis] from [dto]. Returns the applied
     * timestamp in epoch millis when [dto] contains usable rates, or null otherwise.
     */
    private fun applyCurrencyRates(
        dto: CurrencyRatesDto,
        fallbackToNow: Boolean,
    ): Long? {
        val category = UnitRegistry.currencyCategory(dto.rates) ?: return null
        val updatedMillis =
            CurrencySearch.normalizeUpdatedMillis(dto.updated)
                ?: if (fallbackToNow) clockMillis() else null
        val wasEmpty = currencyCategory?.units.isNullOrEmpty()
        currencyCategory = category
        currencyUpdatedMillis = updatedMillis
        // If the user is already on the Currency tab with nothing picked yet, fill
        // in their remembered pair (or USD -> EUR) now that units exist.
        if (converterCategoryIndex == currencyIndex && wasEmpty) {
            applyRememberedUnits(category)
        }
        return updatedMillis ?: clockMillis()
    }

    /**
     * Reopens the converter on the tab and unit pair the user left it on. Uses the awaiting getters
     * because at construction the mirrored preference snapshot may not be hydrated yet.
     */
    private fun restoreConverterSelection() {
        scope?.launch {
            val name = prefs.getSelectedCategoryAwait() ?: return@launch
            val from = prefs.getFromUnitAwait(name)
            val to = prefs.getToUnitAwait(name)
            if (from != null && to != null) lastUnits.putIfAbsent(name, from to to)

            val categories = converterCategories
            val index = categories.indexOfFirst { it.name == name }
            if (index < 0) return@launch
            converterCategoryIndex = index
            savedStateHandle?.set(STATE_CATEGORY_INDEX, index)
            // Currency has no units until rates arrive; loadCurrencyRates applies them then.
            if (categories[index].units.isNotEmpty()) applyRememberedUnits(categories[index])
        }
    }

    private fun restoreFromSavedState() {
        val state = savedStateHandle ?: return
        state.get<String>(STATE_INPUT_TEXT)?.let { converterValueText = it }
        val categories = converterCategories
        state.get<Int>(STATE_CATEGORY_INDEX)?.takeIf { it in categories.indices }?.let { index ->
            converterCategoryIndex = index
            val units = categories[index].units
            val savedFrom = state.get<String>(STATE_FROM_TOKEN)
            val savedTo = state.get<String>(STATE_TO_TOKEN)
            if (savedFrom != null && units.any { it.token == savedFrom }) converterFromToken = savedFrom
            if (savedTo != null && units.any { it.token == savedTo }) converterToToken = savedTo
        }
    }

    /** Stand-in currency category and saved-state keys. */
    companion object {
        private const val TAG = "UnitConverterTab"
        private const val MILLIS_PER_SECOND = 1_000L
        private const val STATE_CATEGORY_INDEX = "converter_category_index"
        private const val STATE_FROM_TOKEN = "converter_from_token"
        private const val STATE_TO_TOKEN = "converter_to_token"
        private const val STATE_INPUT_TEXT = "converter_input_text"

        /** The Currency tab's stand-in before rates load: present so the tab shows, but empty. */
        private val EMPTY_CURRENCY_CATEGORY =
            UnitCategory("Currency", emptyList(), inEquations = false)
    }
}

/** Adapts [UnitConverterTab] to the [UnitConverterActions] interface for ViewModel delegation. */
internal fun converterActionAdapter(tab: UnitConverterTab): UnitConverterActions =
    object : UnitConverterActions {
        override fun selectCategory(index: Int) = tab.selectCategory(index)

        override fun setFrom(token: String) = tab.setFrom(token)

        override fun setTo(token: String) = tab.setTo(token)

        override fun setConverterInput(text: String) = tab.setConverterInput(text)

        override fun swapUnits() = tab.swapUnits()

        override fun retryCurrency() = tab.retryCurrency()
    }
