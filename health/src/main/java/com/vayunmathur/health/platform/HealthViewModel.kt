@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.health.platform
import com.vayunmathur.health.data.FoodDatabase
import com.vayunmathur.health.data.FoodSearchAPI
import com.vayunmathur.health.data.HealthAPI
import com.vayunmathur.library.util.DateNameStyle
import com.vayunmathur.library.util.localizedDayOfWeekNames
import com.vayunmathur.library.util.localizedMonthNames
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.is24Hour
import kotlinx.datetime.isoDayNumber
import kotlin.uuid.Uuid
import android.app.Application
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vayunmathur.health.R
import com.vayunmathur.health.data.HealthDao
import com.vayunmathur.health.data.HealthPrefs
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.Ingredient
import com.vayunmathur.health.data.NutritionData
import com.vayunmathur.health.data.Recipe
import com.vayunmathur.health.data.RecipeIngredient
import com.vayunmathur.health.data.Record
import com.vayunmathur.health.data.RecordType
import com.vayunmathur.health.data.ServingUnit
import com.vayunmathur.health.data.scaledBy
import com.vayunmathur.health.data.storedBodyFatRecord
import com.vayunmathur.health.data.storedBodyWaterMassRecord
import com.vayunmathur.health.data.storedBoneMassRecord
import com.vayunmathur.health.data.storedHeightRecord
import com.vayunmathur.health.data.storedHydrationRecord
import com.vayunmathur.health.data.storedLeanBodyMassRecord
import com.vayunmathur.health.data.storedWeightRecord
import com.vayunmathur.health.domain.Centimeters
import com.vayunmathur.health.domain.Kilograms
import com.vayunmathur.health.domain.Liters
import com.vayunmathur.health.domain.Meters
import com.vayunmathur.health.domain.Percent
import com.vayunmathur.health.ui.HealthMetricConfig
import com.vayunmathur.health.ui.HistoryItem
import com.vayunmathur.health.ui.MetricDashboardData
import androidx.health.connect.client.records.MealType
import com.vayunmathur.library.intents.health.LogMealContract
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.Tuple4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.toKotlinLocalDate
import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

/**
 * ViewModel for the Health app.
 *
 * Owns:
 *  - All HealthConnect / Room health-record queries previously called from composables
 *    (point-in-time metrics for the main page, bar/line chart aggregations).
 *  - Nutrition / hydration logging writes (Room + HealthConnect insert).
 *  - Recipe / Ingredient CRUD (Room).
 *  - PDF → image conversion + InferenceService dispatch for the OpenAssistant extraction flow.
 *
 * Composables should:
 *  - Use `viewModel.<metric>InRange(type, start, end).collectAsState(0.0)` for flow-based reads.
 *  - Call `viewModel.loadMainPageMetrics()`, `viewModel.loadBarChartData(...)`,
 *    etc. from a single `LaunchedEffect` and collect the resulting `StateFlow`.
 *  - Keep purely-UI state (dialog visibility, pager state, focus, text-field cursor) in compose.
 */
class HealthViewModel(
    application: Application,
    private val repository: HealthRepository = HealthRepository.get(application),
) : AndroidViewModel(application) {

    // ============================================================================================
    //  Flow getters — direct passthrough to the repository so callers can `collectAsState(...)`.
    //  Composables wrap them in `remember(...)` when the keys depend on changing values to avoid
    //  re-subscribing every recomposition.
    // ============================================================================================

    fun sumInRange(type: RecordType, start: kotlin.time.Instant, end: kotlin.time.Instant): Flow<Double> =
        repository.sumInRange(type, start, end)

    fun sumNutritionInRange(
        type: RecordType,
        start: kotlin.time.Instant,
        end: kotlin.time.Instant,
    ): Flow<NutritionData> = repository.sumNutritionInRange(type, start, end)

    fun maxInRange(type: RecordType, start: kotlin.time.Instant, end: kotlin.time.Instant): Flow<Double?> =
        repository.maxInRange(type, start, end)

    fun minInRange(type: RecordType, start: kotlin.time.Instant, end: kotlin.time.Instant): Flow<Double?> =
        repository.minInRange(type, start, end)

    private val _hasLoadedRecords = MutableStateFlow(false)

    /** Flips true once any records query emits at least once; detail lists start empty. */
    val hasLoadedRecords: StateFlow<Boolean> = _hasLoadedRecords.asStateFlow()

    fun getAllRecordsInRange(
        type: RecordType,
        start: kotlin.time.Instant,
        end: kotlin.time.Instant,
    ): Flow<List<Record>> = repository.getAllInRange(type, start, end)
        .onEach { _hasLoadedRecords.value = true }

    fun getAllRecordsOfType(type: RecordType): Flow<List<Record>> =
        repository.getRecordsFlow(type)
            .onEach { _hasLoadedRecords.value = true }

    /**
     * Selects the sleep session to show for [day]: searches the window from 12h before the day's
     * start through the day's end and returns the latest-ending session whose end falls on [day].
     * Record-selection business logic lives here, not in the composable.
     */
    fun sleepRecordForDay(day: LocalDate): Flow<Record?> {
        val tz = TimeZone.currentSystemDefault()
        val searchStart = day.atStartOfDayIn(tz).minus(12.hours)
        val searchEnd = day.plus(1, DateTimeUnit.DAY).atStartOfDayIn(tz)
        return repository.getAllInRange(RecordType.Sleep, searchStart, searchEnd)
            .onEach { _hasLoadedRecords.value = true }
            .map { records ->
            records.filter {
                val endLocal = it.endTime.atZone(ZoneId.systemDefault()).toLocalDate().toKotlinLocalDate()
                endLocal == day
            }.maxByOrNull { it.endTime }
        }
    }

    // ============================================================================================
    //  Recipe / Ingredient flows.
    // ============================================================================================

    val allRecipes: Flow<List<Recipe>> get() = repository.getAllRecipesFlow()
    val allIngredients: Flow<List<Ingredient>> get() = repository.getAllIngredientsFlow()
    val ingredientsAsRecipes: Flow<List<Ingredient>> get() = repository.getIngredientsAsRecipesFlow()

    // ============================================================================================
    //  Main page point-in-time metric bundle + startup initial-load state.
    // ============================================================================================

    /** Internal seam allowing unit tests to gate or observe batched latest-record reads. */
    internal var latestRecordsFetcher: suspend (List<RecordType>) -> List<Record> =
        repository::getLatestRecordsByTypes

    private val loadedLock = Any()
    private var hasLoadedTodayVitals = false
    private var hasLoadedDailyAggregates = false
    private var hasLoadedTodayNutrition = false
    private var observedDay: LocalDate? = null
    private var todayJob: Job? = null
    private var mainMetricsJob: Job? = null
    private var backgroundMetricsJob: Job? = null

    private val _hasLoaded = MutableStateFlow(false)

    /**
     * Flips true once initial Room queries for what `Route.Today` displays
     * (Today's grouped daily aggregates, Today's nutrition summary, and Today's
     * four visible vitals: sleep, blood pressure, SpO2, resting HR) have all
     * emitted at least once (even when empty), so [com.vayunmathur.health.Route.Loading]
     * resolves without blocking on the remaining Body-tab metrics.
     */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    private val _todayTotals = MutableStateFlow(TodayDailyTotals())
    val todayTotals: StateFlow<TodayDailyTotals> = _todayTotals.asStateFlow()

    private val _todayShowAllMetrics = MutableStateFlow(HealthPrefs.todayShowAllMetrics(application))

    /** Whether the Today screen shows every metric (`true` = All) or hides empty/zero ones (`false` = Available). */
    val todayShowAllMetrics: StateFlow<Boolean> = _todayShowAllMetrics.asStateFlow()

    fun setTodayShowAllMetrics(showAll: Boolean) {
        if (_todayShowAllMetrics.value == showAll) return
        _todayShowAllMetrics.value = showAll
        HealthPrefs.setTodayShowAllMetrics(getApplication(), showAll)
    }

    private val _todayNutrition = MutableStateFlow(TodayNutritionTotals())
    val todayNutrition: StateFlow<TodayNutritionTotals> = _todayNutrition.asStateFlow()

    private fun updateHasLoadedLocked() {
        if (hasLoadedTodayVitals && hasLoadedDailyAggregates && hasLoadedTodayNutrition) {
            _hasLoaded.value = true
        }
    }

    /**
     * Starts observing Today's grouped daily aggregates and nutrition summary for [today]
     * and triggers [loadMainPageMetrics] once per calendar day. Safe to call from
     * `Navigation`, `TodayPage`, and `NutritionPage`; repeated calls for the same
     * day are no-ops.
     */
    fun ensureInitialLoad(today: LocalDate) {
        if (observedDay == today && todayJob?.isActive == true) return
        observedDay = today
        val (dayStart, dayEnd) = HealthChartData.dayRange(today, TimeZone.currentSystemDefault())
        todayJob?.cancel()
        todayJob = viewModelScope.launch {
            launch {
                repository.aggregateByTypeInRange(TODAY_AGGREGATE_TYPES, dayStart, dayEnd).collect { rows ->
                    _todayTotals.value = toTodayDailyTotals(rows)
                    synchronized(loadedLock) {
                        hasLoadedDailyAggregates = true
                        updateHasLoadedLocked()
                    }
                }
            }
            launch {
                repository.sumNutritionSummaryInRange(RecordType.Nutrition, dayStart, dayEnd).collect { summary ->
                    _todayNutrition.value =
                        TodayNutritionTotals(
                            totals = summary.totals,
                            mealCount = summary.mealCount,
                            mealCalories = summary.totals.calories,
                        )
                    synchronized(loadedLock) {
                        hasLoadedTodayNutrition = true
                        updateHasLoadedLocked()
                    }
                }
            }
        }
        loadMainPageMetrics()
    }

    private fun toTodayDailyTotals(rows: List<HealthDao.TypeRangeAggregate>): TodayDailyTotals {
        val byType = rows.associateBy { it.type }
        return TodayDailyTotals(
            steps = (byType[RecordType.Steps]?.totalValue ?: 0.0).toLong(),
            activeCalories = (byType[RecordType.CaloriesActive]?.totalValue ?: 0.0).toLong(),
            mindfulnessMinutes = (byType[RecordType.Mindfulness]?.totalValue ?: 0.0).toLong(),
            distanceKm = byType[RecordType.Distance]?.totalValue ?: 0.0,
            floors = byType[RecordType.Floors]?.totalValue ?: 0.0,
            // Hydration records store liters; TodayUiState.hydrationMl / unit_ml need milliliters.
            hydrationMl = (byType[RecordType.Hydration]?.totalValue ?: 0.0) * LITERS_TO_ML,
            heartRateMin = byType[RecordType.HeartRate]?.minValue?.toLong() ?: 0L,
            heartRateMax = byType[RecordType.HeartRate]?.maxValue?.toLong() ?: 0L,
            elevationMeters = byType[RecordType.Elevation]?.totalValue ?: 0.0,
            wheelchairPushes = (byType[RecordType.Wheelchair]?.totalValue ?: 0.0).toLong(),
            exerciseMinutes = (byType[RecordType.Exercise]?.totalValue ?: 0.0).toLong(),
        )
    }

    private val _mainPageMetrics = MutableStateFlow(MainPageMetrics())
    val mainPageMetrics: StateFlow<MainPageMetrics> = _mainPageMetrics.asStateFlow()

    fun loadMainPageMetrics() {
        mainMetricsJob?.cancel()
        mainMetricsJob =
            viewModelScope.launch(Dispatchers.IO) {
                // Query Today's four visible vitals first in a single SQLite query so
                // Route.Loading -> Route.Today unblocks immediately, then fetch the
                // remaining 11 Body-tab/secondary point-in-time metrics in a separate
                // background query that never delays hasLoaded.
                val todayVitals = latestRecordsFetcher(TODAY_VITAL_TYPES).associateBy { it.type }
                val sleepMinutes =
                    HealthChartData.lastNightSleepMinutes(
                        todayVitals[RecordType.Sleep],
                        SLEEP_LOOKBACK,
                        MINUTES_PER_HOUR,
                    )
                _mainPageMetrics.update { current ->
                    current.copy(
                        spo2 = todayVitals[RecordType.OxygenSaturation]?.value,
                        rhr = todayVitals[RecordType.RestingHeartRate]?.value?.toLong(),
                        bloodPressure = todayVitals[RecordType.BloodPressure]?.let { it.value to it.secondaryValue },
                        sleepMinutes = sleepMinutes,
                    )
                }
                synchronized(loadedLock) {
                    hasLoadedTodayVitals = true
                    updateHasLoadedLocked()
                }
                loadBackgroundMetrics()
            }
    }

    /** Body-tab and secondary point-in-time metrics fetched in a single background query. */
    private fun loadBackgroundMetrics() {
        backgroundMetricsJob?.cancel()
        backgroundMetricsJob =
            viewModelScope.launch(Dispatchers.IO) {
                val background = latestRecordsFetcher(BACKGROUND_METRIC_TYPES).associateBy { it.type }
                _mainPageMetrics.update { current ->
                    current.copy(
                        br = background[RecordType.RespiratoryRate]?.value,
                        hrv = background[RecordType.HeartRateVariabilityRmssd]?.value,
                        skinTemp = background[RecordType.SkinTemperature]?.value,
                        vo2Max = background[RecordType.Vo2Max]?.value,
                        bloodGlucose = background[RecordType.BloodGlucose]?.value,
                        height = background[RecordType.Height]?.value,
                        weight = background[RecordType.Weight]?.value,
                        bodyFat = background[RecordType.BodyFat]?.value,
                        boneMass = background[RecordType.BoneMass]?.value,
                        leanBodyMass = background[RecordType.LeanBodyMass]?.value,
                        bodyWaterMass = background[RecordType.BodyWaterMass]?.value,
                    )
                }
            }
    }

    // ============================================================================================
    //  Bar / line chart aggregated data.
    // ============================================================================================

    private val _barChartData = MutableStateFlow(MetricDashboardData())
    val barChartData: StateFlow<MetricDashboardData> = _barChartData.asStateFlow()

    private val _hasLoadedBarChart = MutableStateFlow(false)

    /** Flips true once the first chart query lands; the chart starts with no data. */
    val hasLoadedBarChart: StateFlow<Boolean> = _hasLoadedBarChart.asStateFlow()

    private var barChartJob: Job? = null

    fun loadBarChartData(config: HealthMetricConfig, anchorDate: LocalDate, selectedTab: Int) {
        // Default dispatcher: the DAO calls suspend onto Room's own pool, and the
        // sortedBy/groupBy/Map chains in getListOfAverages/getListOfSums run on
        // the launching coroutine. Without this, those CPU-bound chains run on
        // Dispatchers.Main (the default for viewModelScope) and stall the frame.
        // Cancel any earlier query so a slow previous tab/date cannot overwrite a newer selection.
        barChartJob?.cancel()
        barChartJob = viewModelScope.launch(Dispatchers.Default) {
            val tz = TimeZone.currentSystemDefault()
            val resources = getApplication<Application>().resources

            val (startDate, endDate, periodType, periodType2) =
                HealthChartData.resolveChartRange(anchorDate, selectedTab)
            val startTime = startDate.atStartOfDayIn(tz)
            val endTime = endDate.atStartOfDayIn(tz)
            val endTimeNow = if (Clock.System.now() < endTime) Clock.System.now() else endTime

            val (rawPairs, rawPairsHistory) = HealthChartData.queryChartPairs(
                config, repository, startTime, endTimeNow, periodType, periodType2,
            )
            val (mappedChart, mappedSecondaryChart) = HealthChartData.mapChartSeries(
                config, selectedTab, startDate, rawPairs, is24Hour(getApplication()),
            )
            val history = HealthChartData.buildHistoryItems(
                config, selectedTab, startDate, resources, rawPairsHistory,
            )

            _barChartData.value = HealthChartData.buildDashboardData(
                config, selectedTab, startDate, rawPairs, mappedChart, mappedSecondaryChart, history,
            )
            _hasLoadedBarChart.value = true
        }
    }

    // ============================================================================================
    //  Nutrition / hydration logging.
    // ============================================================================================

    fun deleteRecord(record: Record) {
        viewModelScope.launch { HealthAPI.deleteRecord(record) }
    }

    /** Stores [record] in Room, mirrors it to Health Connect, and refreshes the body metrics. */
    private fun logStoredRecord(record: Record, refreshBodyMetrics: Boolean = true) {
        viewModelScope.launch {
            repository.upsert(listOf(record))
            HealthAPI.writeHealthRecord(record)
            if (refreshBodyMetrics) loadMainPageMetrics()
        }
    }

    /** Logs hydration as a typed volume: stored litres, mirrored as litres. */
    fun logHydration(volume: Liters, time: java.time.Instant) {
        logStoredRecord(
            storedHydrationRecord(Uuid.random().toString(), time, time.plusSeconds(1), volume),
            refreshBodyMetrics = false,
        )
    }

    @Deprecated(
        "Bare doubles carry no unit; log a typed value instead (Liters for hydration, " +
            "Kilograms/Meters/Centimeters/Percent for body metrics) so the stored unit is checked. " +
            "See the typed write seam in data/TypedRecords.kt.",
    )
    fun logHydration(liters: Double, time: java.time.Instant) = logHydration(Liters(liters), time)

    /** Logs weight as a typed mass: stored kilograms, mirrored as kilograms. */
    fun logWeight(weight: Kilograms, time: java.time.Instant) =
        logStoredRecord(storedWeightRecord(Uuid.random().toString(), time, weight, RecordType.Weight.name))

    /** Logs height as a typed length: stored metres, mirrored as metres. */
    fun logHeight(height: Meters, time: java.time.Instant) =
        logStoredRecord(storedHeightRecord(Uuid.random().toString(), time, height, RecordType.Height.name))

    /** Logs height as entered/displayed (cm): the cm→m conversion is [Centimeters.toMeters]. */
    fun logHeight(height: Centimeters, time: java.time.Instant) = logHeight(height.toMeters(), time)

    /** Logs body fat as a typed percent: stored 0–100, mirrored as a percentage. */
    fun logBodyFat(bodyFat: Percent, time: java.time.Instant) =
        logStoredRecord(storedBodyFatRecord(Uuid.random().toString(), time, bodyFat, RecordType.BodyFat.name))

    /** Logs lean body mass as a typed mass: stored kilograms. */
    fun logLeanBodyMass(mass: Kilograms, time: java.time.Instant) = logStoredRecord(
        storedLeanBodyMassRecord(Uuid.random().toString(), time, mass, RecordType.LeanBodyMass.name)
    )

    /** Logs bone mass as a typed mass: stored kilograms. */
    fun logBoneMass(mass: Kilograms, time: java.time.Instant) =
        logStoredRecord(storedBoneMassRecord(Uuid.random().toString(), time, mass, RecordType.BoneMass.name))

    /** Logs body water mass as a typed mass: stored kilograms. */
    fun logBodyWaterMass(mass: Kilograms, time: java.time.Instant) = logStoredRecord(
        storedBodyWaterMassRecord(Uuid.random().toString(), time, mass, RecordType.BodyWaterMass.name)
    )

    @Deprecated(
        "Bare doubles carry no unit; log a typed value instead (Kilograms, Meters, " +
            "Centimeters or Percent via logWeight/logHeight/logBodyFat/...) so the stored " +
            "unit is checked. See the typed write seam in data/TypedRecords.kt. This overload " +
            "keeps its original semantics: [value] is already in the stored unit.",
    )
    fun logBodyMetric(type: RecordType, value: Double, time: java.time.Instant) {
        logStoredRecord(
            Record(
                id = Uuid.random().toString(),
                index = 0,
                type = type,
                startTime = time,
                endTime = time,
                value = value,
                metadata = type.name,
            )
        )
    }

    /** Type representing log meal target. */
    sealed class LogMealTarget {
        /** Immutable value describing from recipe; carries recipeId, name. */
        data class FromRecipe(val recipeId: String, val name: String) : LogMealTarget()
        /** Immutable value describing from ingredient; carries ingredient. */
        data class FromIngredient(val ingredient: Ingredient) : LogMealTarget()
    }

    fun logMeal(target: LogMealTarget, quantity: Double, time: java.time.Instant) {
        viewModelScope.launch {
            val nutrition: NutritionData = when (target) {
                is LogMealTarget.FromRecipe ->
                    HealthChartData.computeRecipeNutrition(repository, target.recipeId, quantity)
                is LogMealTarget.FromIngredient ->
                    // Quantity is in 100g units (the dialog labels it
                    // "Quantity x 100g") and the facts are per 100g, so this
                    // is a plain scale of every field, micronutrients included.
                    target.ingredient.nutritionData.scaledBy(quantity)
            }
            val displayName = when (target) {
                is LogMealTarget.FromRecipe -> target.name
                is LogMealTarget.FromIngredient -> target.ingredient.displayName
            }
            // Nutrition is a payload record, not a unit-sensitive scalar (value is
            // kilocalories; per-field units are NutritionStoredUnits), so it keeps
            // direct construction. Unit-sensitive scalars go through TypedRecords.
            val record = Record(
                id = Uuid.random().toString(),
                index = 0,
                type = RecordType.Nutrition,
                startTime = time,
                endTime = time.plusSeconds(1),
                value = nutrition.calories,
                nutritionData = nutrition,
                metadata = displayName,
            )
            repository.upsert(listOf(record))
            HealthAPI.writeHealthRecord(record)
        }
    }

    /**
     * Logs a meal delivered via [LogMealContract.ACTION_LOG_MEAL] into both Room and
     * Health Connect, scaling macro totals to [servings].
     */
    fun logExternalMeal(
        payload: LogMealContract.Payload,
        servings: Double,
        mealType: LogMealContract.MealType = payload.mealType,
        time: java.time.Instant = java.time.Instant.now(),
    ) {
        viewModelScope.launch {
            val scaled = payload.scaledToServings(servings)
            val nutrition = NutritionData(
                calories = scaled.caloriesKcal,
                protein = scaled.proteinGrams,
                carbohydrates = scaled.carbsGrams,
                fat = scaled.fatGrams,
                fiber = scaled.fiberGrams,
                sugar = scaled.sugarGrams,
                sodium = scaled.sodiumMg,
            )
            val record = Record(
                id = Uuid.random().toString(),
                index = 0,
                type = RecordType.Nutrition,
                startTime = time,
                endTime = time.plusSeconds(1),
                value = nutrition.calories,
                nutritionData = nutrition,
                metadata = scaled.title,
            )
            repository.upsert(listOf(record))
            HealthAPI.writeHealthRecord(record, mealType.toHealthConnectMealType())
            AppMessages.show("Logged ${scaled.title}")
        }
    }

    private fun LogMealContract.MealType.toHealthConnectMealType(): Int =
        when (this) {
            LogMealContract.MealType.UNKNOWN -> MealType.MEAL_TYPE_UNKNOWN
            LogMealContract.MealType.BREAKFAST -> MealType.MEAL_TYPE_BREAKFAST
            LogMealContract.MealType.LUNCH -> MealType.MEAL_TYPE_LUNCH
            LogMealContract.MealType.DINNER -> MealType.MEAL_TYPE_DINNER
            LogMealContract.MealType.SNACK -> MealType.MEAL_TYPE_SNACK
        }

    // ============================================================================================
    //  Recipe / Ingredient CRUD.
    // ============================================================================================

    fun insertIngredient(ingredient: Ingredient) {
        viewModelScope.launch { repository.insertIngredient(ingredient) }
    }

    fun updateIngredient(ingredient: Ingredient) {
        viewModelScope.launch { repository.updateIngredient(ingredient) }
    }

    fun deleteIngredient(ingredient: Ingredient) {
        viewModelScope.launch {
            try {
                repository.deleteIngredient(ingredient)
            } catch (e: android.database.sqlite.SQLiteConstraintException) {
                Log.status(TAG, "Failed to delete ingredient ${ingredient.id}: ${e.message}")
                com.vayunmathur.library.util.AppMessages.show(
                    "Couldn\u2019t delete ingredient because it is used in a recipe.",
                )
            }
        }
    }

    fun deleteRecipe(recipe: Recipe) {
        viewModelScope.launch { repository.deleteRecipe(recipe) }
    }

    suspend fun getUnitsForIngredient(ingredientId: String): List<ServingUnit> =
        withContext(Dispatchers.IO) { repository.getUnitsForIngredient(ingredientId) }

    /** Loaded recipe + its resolved ingredient rows. */
    data class RecipeEditLoad(
        val name: String,
        val ingredients: List<RecipeIngredientLoad>,
    )

    /** A row in the editor: the ingredient, its serving unit, and the quantity. */
    data class RecipeIngredientLoad(
        val ingredient: Ingredient,
        val unit: ServingUnit,
        val quantity: Double,
    )

    suspend fun loadRecipeForEdit(recipeId: String): RecipeEditLoad? = withContext(Dispatchers.IO) {
        val recipe = repository.getRecipe(recipeId) ?: return@withContext null
        val ingredients = repository.getIngredientsForRecipe(recipeId)
        val rows = ingredients.mapNotNull { ri ->
            val ing = repository.getIngredient(ri.ingredientId)
            val units = repository.getUnitsForIngredient(ri.ingredientId)
            val unit = units.find { it.id == ri.unitId }
            if (ing != null && unit != null) RecipeIngredientLoad(ing, unit, ri.quantity) else null
        }
        RecipeEditLoad(recipe.name, rows)
    }

    fun saveRecipe(
        existingRecipeId: String?,
        name: String,
        items: List<RecipeIngredientLoad>,
        onComplete: () -> Unit,
    ) {
        viewModelScope.launch {
            val id = existingRecipeId ?: Uuid.random().toString()
            repository.saveRecipe(
                recipe = Recipe(id = id, name = name),
                ingredients = items.map { it.ingredient },
                units = items.map { it.unit },
                recipeIngredients = items.map { row ->
                    RecipeIngredient(
                        id = Uuid.random().toString(),
                        recipeId = id,
                        ingredientId = row.ingredient.id,
                        quantity = row.quantity,
                        unitId = row.unit.id,
                    )
                },
            )
            withContext(Dispatchers.Main) { onComplete() }
        }
    }

    /** Result of an ingredient search dialog query. */
    data class IngredientSearchResults(
        val remote: List<FoodSearchAPI.SearchResult>,
        val local: List<Ingredient>,
    )

    suspend fun searchIngredients(query: String, includeLocal: Boolean): IngredientSearchResults =
        withContext(Dispatchers.IO) {
            val remote = FoodSearchAPI.searchIngredients(query)
            val local = if (includeLocal) repository.searchIngredients(query) else emptyList()
            IngredientSearchResults(remote, local)
        }

    // --- Food database -----------------------------------------------------

    /** Whether the bundled nutrition database has been unpacked yet. */
    val foodDatabaseStatus: StateFlow<FoodDatabase.Status> = FoodDatabase.status

    /**
     * Expand the food database shipped in the APK, if that hasn't happened
     * yet. Safe to call whenever a screen needing ingredient search appears -
     * it returns immediately once unpacked.
     *
     * The job is held here rather than in a composable so leaving the screen
     * mid-expansion doesn't cancel it and force the work to start over.
     */
    private var foodDatabaseJob: Job? = null

    fun prepareFoodDatabase() {
        if (foodDatabaseJob?.isActive == true) return
        foodDatabaseJob = viewModelScope.launch { FoodDatabase.prepare() }
    }

    /** Shared constants and helpers for HealthViewModel. */
    companion object {
        private const val TAG = "HealthViewModel"

        /** How far back a sleep record may end and still count as "last night". */
        private val SLEEP_LOOKBACK = java.time.Duration.ofHours(12)

        /** Sleep is stored in hours; the dashboard shows minutes. */
        private const val MINUTES_PER_HOUR = 60L

        /** Hydration is stored in liters; the Today dashboard shows milliliters. */
        private const val LITERS_TO_ML = 1000.0

        /** Daily scalar metric types aggregated in one grouped query for the Today dashboard. */
        internal val TODAY_AGGREGATE_TYPES: List<RecordType> =
            listOf(
                RecordType.Steps,
                RecordType.CaloriesActive,
                RecordType.Mindfulness,
                RecordType.Distance,
                RecordType.Floors,
                RecordType.Hydration,
                RecordType.HeartRate,
                RecordType.Elevation,
                RecordType.Wheelchair,
                RecordType.Exercise,
            )

        /** The four point-in-time vitals rendered on `Route.Today` (gate `hasLoaded`). */
        internal val TODAY_VITAL_TYPES: List<RecordType> =
            listOf(
                RecordType.OxygenSaturation,
                RecordType.RestingHeartRate,
                RecordType.BloodPressure,
                RecordType.Sleep,
            )

        /** The 11 Body-tab and secondary point-in-time metrics loaded in the background. */
        internal val BACKGROUND_METRIC_TYPES: List<RecordType> =
            listOf(
                RecordType.RespiratoryRate,
                RecordType.HeartRateVariabilityRmssd,
                RecordType.SkinTemperature,
                RecordType.Vo2Max,
                RecordType.BloodGlucose,
                RecordType.Height,
                RecordType.Weight,
                RecordType.BodyFat,
                RecordType.BoneMass,
                RecordType.LeanBodyMass,
                RecordType.BodyWaterMass,
            )

        /**
         * Week-tab slot fill: returns all 7 Sunday..Saturday days of the week
         * containing [weekStart], each paired with its value (or null when that
         * day has no records). DAO rows are keyed by epoch day.
         */
        internal fun fillWeekSeries(
            weekStart: LocalDate,
            valuesByEpochDay: Map<Long, Pair<Double?, Double?>>,
        ): List<Triple<LocalDate, Double?, Double?>> =
            (0 until HealthChartData.DAYS_PER_WEEK).map { offset ->
                val date = weekStart.plus(offset, DateTimeUnit.DAY)
                val pair = valuesByEpochDay[date.toEpochDays().toLong()]
                Triple(date, pair?.first, pair?.second)
            }
    }
}

/** Creates health view model instances. */
class HealthViewModelFactory(
    private val application: Application,
    private val repository: HealthRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(HealthViewModel::class.java))
        return HealthViewModel(application, repository) as T
    }
}

/** Point-in-time metric bundle for the Home screen. */
data class MainPageMetrics(
    val br: Double? = null,
    val spo2: Double? = null,
    val hrv: Double? = null,
    val rhr: Long? = null,
    val skinTemp: Double? = null,
    val vo2Max: Double? = null,
    val bloodGlucose: Double? = null,
    val bloodPressure: Pair<Double, Double>? = null,
    val sleepMinutes: Long? = null,
    val height: Double? = null,
    val weight: Double? = null,
    val bodyFat: Double? = null,
    val boneMass: Double? = null,
    val leanBodyMass: Double? = null,
    val bodyWaterMass: Double? = null,
)

/** Live daily aggregate totals for the Today tab. */
data class TodayDailyTotals(
    val steps: Long = 0L,
    val activeCalories: Long = 0L,
    val mindfulnessMinutes: Long = 0L,
    val distanceKm: Double = 0.0,
    val floors: Double = 0.0,
    val hydrationMl: Double = 0.0,
    val heartRateMin: Long = 0L,
    val heartRateMax: Long = 0L,
    val elevationMeters: Double = 0.0,
    val wheelchairPushes: Long = 0L,
    val exerciseMinutes: Long = 0L,
)

/** Live daily nutrition summary for the Nutrition tab. */
data class TodayNutritionTotals(
    val totals: NutritionData = NutritionData(),
    val mealCount: Int = 0,
    val mealCalories: Double = 0.0,
)
