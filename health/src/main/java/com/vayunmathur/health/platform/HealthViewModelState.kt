package com.vayunmathur.health.platform

import android.app.Application
import androidx.health.connect.client.records.MealType
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.vayunmathur.health.data.HealthDao
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.NutritionData
import com.vayunmathur.health.data.RecordType
import com.vayunmathur.library.intents.health.LogMealContract

private const val LITERS_TO_ML = 1000.0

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

internal fun List<HealthDao.TypeRangeAggregate>.toTodayDailyTotals(): TodayDailyTotals {
    val byType = associateBy { it.type }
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

internal fun LogMealContract.MealType.toHealthConnectMealType(): Int =
    when (this) {
        LogMealContract.MealType.UNKNOWN -> MealType.MEAL_TYPE_UNKNOWN
        LogMealContract.MealType.BREAKFAST -> MealType.MEAL_TYPE_BREAKFAST
        LogMealContract.MealType.LUNCH -> MealType.MEAL_TYPE_LUNCH
        LogMealContract.MealType.DINNER -> MealType.MEAL_TYPE_DINNER
        LogMealContract.MealType.SNACK -> MealType.MEAL_TYPE_SNACK
    }
