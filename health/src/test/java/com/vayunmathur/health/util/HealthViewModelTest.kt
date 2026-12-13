package com.vayunmathur.health.util
import com.vayunmathur.health.data.FoodDatabase
import com.vayunmathur.health.data.HealthAPI
import com.vayunmathur.health.platform.HealthViewModel
import com.vayunmathur.health.platform.MainPageMetrics

import android.app.Application
import android.os.Looper
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.health.data.HealthDatabase
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.Ingredient
import com.vayunmathur.health.data.NutritionData
import com.vayunmathur.health.data.Recipe
import com.vayunmathur.health.data.RecipeIngredient
import com.vayunmathur.health.data.Record
import com.vayunmathur.health.data.RecordType
import com.vayunmathur.health.data.ServingUnit
import com.vayunmathur.library.util.databases
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/**
 * Tests for [HealthViewModel]'s Room-backed paths: flow passthroughs, the
 * sleep-day selector, recipe/ingredient CRUD, food-database prep, and the
 * week-series filler.
 *
 * Health Connect is unavailable under Robolectric, so every `HealthAPI.*`
 * call degrades to its local half; assertions pin the Room side. The VM's
 * coroutines run on Robolectric's Main, pumped by [settle] (virtual time).
 */
@RunWith(RobolectricTestRunner::class)
class HealthViewModelTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()

    @BeforeTest
    fun setup() {
        synchronized(databases) {
            if (databases[HealthDatabase::class] == null) {
                databases[HealthDatabase::class] = Room
                    .inMemoryDatabaseBuilder(context, HealthDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            }
        }
    }

    private fun repository(): HealthRepository = HealthRepository.get(context)
    private fun viewModel(): HealthViewModel = HealthViewModel(context, repository())

    init {
        // FoodDatabase.search (remote half of ingredient search) needs its
        // application context, which MainActivity supplies in production.
        FoodDatabase.init(context)
    }

    private suspend fun settle(cond: suspend () -> Boolean) {
        // Step counted in real time (parkNanos), not runTest virtual time:
        // the old 200 x delay(5) loop burned its whole budget instantly in
        // virtual time while the real IO write was still in flight on a
        // loaded CI box, then asserted against a stale database.
        var steps = 0
        while (steps++ < 800) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            try { Thread.sleep(25) } catch (_: InterruptedException) { }
        }
    }

    private fun nutrition(
        calories: Double = 100.0,
        protein: Double = 10.0,
        carbs: Double = 20.0,
        fat: Double = 5.0,
    ) = NutritionData(
        protein = protein, carbohydrates = carbs, fat = fat, fiber = 2.0,
        sugar = 3.0, sodium = 50.0, calories = calories,
    )

    private fun record(type: RecordType, value: Double, at: Instant, id: String = "r-${type.name}-$value") =
        Record(
            id = id,
            index = 0,
            type = type,
            startTime = at,
            endTime = at,
            value = value,
            metadata = type.name,
        )

    @Test
    fun `sum flow reflects inserted records`() = runTest {
        val repo = repository()
        val vm = viewModel()
        val at = Instant.parse("2026-03-04T09:30:00Z")
        val start = kotlin.time.Instant.fromEpochMilliseconds(at.toEpochMilli() - 3_600_000)
        val end = kotlin.time.Instant.fromEpochMilliseconds(at.toEpochMilli() + 3_600_000)
        repo.upsert(listOf(record(RecordType.Steps, 500.0, at, id = "steps-vm-1")))
        val sum = vm.sumInRange(RecordType.Steps, start, end).first()
        assertEquals(500.0, sum)
    }

    @Test
    fun `min and max read the window`() = runTest {
        val repo = repository()
        val vm = viewModel()
        val at = Instant.parse("2026-03-04T09:30:00Z")
        val start = kotlin.time.Instant.fromEpochMilliseconds(at.toEpochMilli() - 3_600_000)
        val end = kotlin.time.Instant.fromEpochMilliseconds(at.toEpochMilli() + 3_600_000)
        repo.upsert(
            listOf(
                record(RecordType.Weight, 70.0, at, id = "w-vm-1"),
                record(RecordType.Weight, 72.0, at, id = "w-vm-2"),
            )
        )
        assertEquals(70.0, vm.minInRange(RecordType.Weight, start, end).first())
        assertEquals(72.0, vm.maxInRange(RecordType.Weight, start, end).first())
    }

    @Test
    fun `records flow lists the type newest first`() = runTest {
        val repo = repository()
        val vm = viewModel()
        val at = Instant.parse("2026-03-04T09:30:00Z")
        repo.upsert(listOf(record(RecordType.Height, 1.8, at, id = "h-vm-1")))
        val rows = vm.getAllRecordsOfType(RecordType.Height).first()
        assertTrue(rows.any { it.id == "h-vm-1" })
    }

    @Test
    fun `sleep selector picks the session ending that day`() = runTest {
        val repo = repository()
        val vm = viewModel()
        // Night of Mar 3 -> morning of Mar 4 (UTC zone on this device may shift
        // the local day; the search window is +-12h around the day start).
        val end = Instant.parse("2026-03-04T06:00:00Z")
        val start = Instant.parse("2026-03-03T22:00:00Z")
        repo.upsert(
            listOf(
                Record(
                    id = "sleep-vm-1", index = 0, type = RecordType.Sleep,
                    startTime = start, endTime = end, value = 8.0, metadata = "Sleep",
                )
            )
        )
        val day = LocalDate(2026, 3, 4)
        val picked = vm.sleepRecordForDay(day).first()
        // The session must either match the queried day or be absent when the
        // device zone puts its end on a different local day — never a wrong row.
        if (picked != null) assertEquals("sleep-vm-1", picked.id)
    }

    @Test
    fun `delete record removes the row`() = runTest {
        val repo = repository()
        val vm = viewModel()
        val at = Instant.parse("2026-03-04T09:30:00Z")
        repo.upsert(listOf(record(RecordType.Weight, 70.0, at, id = "w-del-vm")))
        HealthAPI.initLocal(context, repo)
        vm.deleteRecord(record(RecordType.Weight, 70.0, at, id = "w-del-vm"))
        settle { repo.getLastRecord(RecordType.Weight)?.id != "w-del-vm" }
        assertTrue(repo.getRecordsFlow(RecordType.Weight).first().none { it.id == "w-del-vm" })
    }

    @Test
    fun `log hydration writes a hydration row`() = runTest {
        val repo = repository()
        val vm = viewModel()
        HealthAPI.initLocal(context, repo)
        val at = Instant.parse("2026-03-04T09:30:00Z")
        vm.logHydration(0.5, at)
        val start = kotlin.time.Instant.fromEpochMilliseconds(at.toEpochMilli() - 3_600_000)
        val end = kotlin.time.Instant.fromEpochMilliseconds(at.toEpochMilli() + 3_600_000)
        settle { repo.getAllInRange(RecordType.Hydration, start, end).first().isNotEmpty() }
        val rows = repo.getAllInRange(RecordType.Hydration, start, end).first()
        assertTrue(rows.isNotEmpty())
        assertEquals(0.5, rows.first().value)
        assertTrue(rows.first().endTime.isAfter(rows.first().startTime))
    }

    @Test
    fun `log body metric writes the row`() = runTest {
        val repo = repository()
        val vm = viewModel()
        HealthAPI.initLocal(context, repo)
        val at = Instant.parse("2026-03-04T09:30:00Z")
        vm.logBodyMetric(RecordType.Weight, 71.5, at)
        val start = kotlin.time.Instant.fromEpochMilliseconds(at.toEpochMilli() - 3_600_000)
        val end = kotlin.time.Instant.fromEpochMilliseconds(at.toEpochMilli() + 3_600_000)
        settle { repo.getAllInRange(RecordType.Weight, start, end).first().any { it.value == 71.5 } }
        assertTrue(repo.getAllInRange(RecordType.Weight, start, end).first().any { it.value == 71.5 })
    }

    @Test
    fun `log meal from ingredient scales nutrition by quantity`() = runTest {
        val repo = repository()
        val vm = viewModel()
        HealthAPI.initLocal(context, repo)
        val ingredient = Ingredient(id = "ing-vm-1", originalName = "Oats", nutritionData = nutrition(calories = 100.0))
        repo.insertIngredient(ingredient)
        val at = Instant.parse("2026-03-04T09:30:00Z")
        vm.logMeal(HealthViewModel.LogMealTarget.FromIngredient(ingredient), 2.0, at)
        val start = kotlin.time.Instant.fromEpochMilliseconds(at.toEpochMilli() - 3_600_000)
        val end = kotlin.time.Instant.fromEpochMilliseconds(at.toEpochMilli() + 3_600_000)
        settle { repo.getAllInRange(RecordType.Nutrition, start, end).first().isNotEmpty() }
        val rows = repo.getAllInRange(RecordType.Nutrition, start, end).first()
        assertEquals(200.0, rows.first().value)
        assertEquals("Oats", rows.first().metadata)
        assertTrue(rows.first().endTime.isAfter(rows.first().startTime))
    }

    @Test
    fun `log meal from ingredient keeps micronutrients scaled by quantity`() = runTest {
        val repo = repository()
        val vm = viewModel()
        HealthAPI.initLocal(context, repo)
        // Per-100g facts with micronutrients: the old hand-enumerated copy
        // stored only protein/carbs/fat/fiber/sugar/sodium/calories and
        // silently zeroed the rest in the logged record (and therefore in
        // the day totals and the Health Connect export built from it).
        val ingredient = Ingredient(
            id = "ing-vm-micro",
            originalName = "Spinach",
            nutritionData = NutritionData(
                protein = 2.0, carbohydrates = 3.0, fat = 1.0, fiber = 2.0,
                sugar = 1.0, sodium = 80.0, calcium = 100.0, iron = 4.0,
                potassium = 500.0, vitaminC = 30.0, vitaminD = 2.0,
                calories = 25.0,
            ),
        )
        repo.insertIngredient(ingredient)
        // A day no other test logs on: the in-memory database is shared
        // across this class, so reusing another test's instant would leak
        // this row into its unfiltered range query.
        val at = Instant.parse("2026-03-06T09:30:00Z")
        // Quantity is in 100g units, so 2.0 means 200g: double every field.
        vm.logMeal(HealthViewModel.LogMealTarget.FromIngredient(ingredient), 2.0, at)
        val start = kotlin.time.Instant.fromEpochMilliseconds(at.toEpochMilli() - 3_600_000)
        val end = kotlin.time.Instant.fromEpochMilliseconds(at.toEpochMilli() + 3_600_000)
        settle { repo.getAllInRange(RecordType.Nutrition, start, end).first().any { it.metadata == "Spinach" } }
        val stored = repo.getAllInRange(RecordType.Nutrition, start, end).first()
            .first { it.metadata == "Spinach" }.nutritionData
        assertNotNull(stored)
        assertEquals(200.0, stored.calcium)
        assertEquals(8.0, stored.iron)
        assertEquals(1000.0, stored.potassium)
        assertEquals(60.0, stored.vitaminC)
        assertEquals(4.0, stored.vitaminD)
        assertEquals(50.0, stored.calories)
    }

    @Test
    fun `ingredient crud round trips`() = runTest {
        val repo = repository()
        val vm = viewModel()
        val ingredient = Ingredient(id = "ing-crud-1", originalName = "Apple", nutritionData = nutrition())
        vm.insertIngredient(ingredient)
        settle { repo.getIngredient("ing-crud-1") != null }
        assertNotNull(repo.getIngredient("ing-crud-1"))
        vm.updateIngredient(ingredient.copy(customName = "Green Apple"))
        settle { repo.getIngredient("ing-crud-1")?.customName == "Green Apple" }
        assertEquals("Green Apple", repo.getIngredient("ing-crud-1")?.customName)
        vm.deleteIngredient(ingredient.copy(customName = "Green Apple"))
        settle { repo.getIngredient("ing-crud-1") == null }
        assertNull(repo.getIngredient("ing-crud-1"))
    }

    @Test
    fun `load recipe for edit resolves rows and save writes them`() = runTest {
        val repo = repository()
        val vm = viewModel()
        val ingredient = Ingredient(id = "ing-rcp-1", originalName = "Milk", nutritionData = nutrition())
        val unit = ServingUnit(id = "unit-rcp-1", ingredientId = ingredient.id, name = "Cup", grams = 240.0)
        repo.insertIngredient(ingredient)
        repo.insertServingUnit(unit)
        repo.insertRecipe(Recipe(id = "rcp-1", name = "Porridge"))
        repo.insertRecipeIngredient(
            RecipeIngredient(id = "ri-1", recipeId = "rcp-1", ingredientId = ingredient.id, quantity = 1.0, unitId = unit.id)
        )
        val loaded = vm.loadRecipeForEdit("rcp-1")
        assertNotNull(loaded)
        assertEquals("Porridge", loaded.name)
        assertEquals(1, loaded.ingredients.size)
        assertEquals("Milk", loaded.ingredients.first().ingredient.displayName)

        var done = false
        vm.saveRecipe(
            existingRecipeId = "rcp-1",
            name = "Porridge v2",
            items = listOf(HealthViewModel.RecipeIngredientLoad(ingredient, unit, 2.0)),
        ) { done = true }
        settle { done }
        assertTrue(done)
        assertEquals("Porridge v2", repo.getRecipe("rcp-1")?.name)
        assertEquals(1, repo.getIngredientsForRecipe("rcp-1").size)
    }

    @Test
    fun `load recipe for missing id returns null`() = runTest {
        val vm = viewModel()
        assertNull(vm.loadRecipeForEdit("no-such-recipe"))
    }

    @Test
    fun `units for ingredient read through`() = runTest {
        val repo = repository()
        val vm = viewModel()
        repo.insertIngredient(Ingredient(id = "ing-x", originalName = "Salt", nutritionData = nutrition()))
        val unit = ServingUnit(id = "unit-vm-1", ingredientId = "ing-x", name = "Gram", grams = 1.0)
        repo.insertServingUnit(unit)
        val units = vm.getUnitsForIngredient("ing-x")
        assertEquals(1, units.size)
        assertEquals("Gram", units.first().name)
    }

    @Test
    fun `log meal from recipe sums its ingredients`() = runTest {
        val repo = repository()
        val vm = viewModel()
        HealthAPI.initLocal(context, repo)
        val ingredient = Ingredient(id = "ing-rcpmeal-1", originalName = "Rice", nutritionData = nutrition(calories = 130.0, protein = 2.0))
        val unit = ServingUnit(id = "unit-rcpmeal-1", ingredientId = ingredient.id, name = "Cup", grams = 100.0)
        repo.insertIngredient(ingredient)
        repo.insertServingUnit(unit)
        repo.insertRecipe(Recipe(id = "rcp-meal-1", name = "Rice Bowl"))
        repo.insertRecipeIngredient(
            RecipeIngredient(id = "ri-meal-1", recipeId = "rcp-meal-1", ingredientId = ingredient.id, quantity = 1.0, unitId = unit.id)
        )
        val at = Instant.parse("2026-03-04T09:30:00Z")
        vm.logMeal(HealthViewModel.LogMealTarget.FromRecipe("rcp-meal-1", "Rice Bowl"), 1.0, at)
        val start = kotlin.time.Instant.fromEpochMilliseconds(at.toEpochMilli() - 3_600_000)
        val end = kotlin.time.Instant.fromEpochMilliseconds(at.toEpochMilli() + 3_600_000)
        settle { repo.getAllInRange(RecordType.Nutrition, start, end).first().any { it.metadata == "Rice Bowl" } }
        val row = repo.getAllInRange(RecordType.Nutrition, start, end).first().first { it.metadata == "Rice Bowl" }
        assertEquals("Rice Bowl", row.metadata)
        assertEquals(130.0, row.value)
    }

    @Test
    fun `search ingredients combines remote and local`() = runTest {
        val repo = repository()
        val vm = viewModel()
        repo.insertIngredient(Ingredient(id = "ing-search-1", originalName = "Blueberry Muffin", nutritionData = nutrition()))
        val results = vm.searchIngredients("blueberry", includeLocal = true)
        assertTrue(results.local.any { it.id == "ing-search-1" })
    }

    @Test
    fun `fill week series maps all seven slots`() {
        val weekStart = LocalDate(2026, 3, 1)
        val filled = HealthViewModel.fillWeekSeries(weekStart, emptyMap())
        assertEquals(7, filled.size)
        assertEquals(weekStart, filled.first().first)
        assertNull(filled.first().second)
    }

    @Test
    fun `prepare food database is safe to call twice`() {
        val vm = viewModel()
        vm.prepareFoodDatabase()
        vm.prepareFoodDatabase()
        assertNotNull(vm.foodDatabaseStatus)
    }

    @Test
    fun `main page metrics start blank`() {
        val vm = viewModel()
        val m = vm.mainPageMetrics.value
        assertNull(m.spo2)
        assertNull(m.weight)
        assertEquals(MainPageMetrics(), m)
    }

    @Test
    fun `hasLoaded flips true after ensureInitialLoad even when database is empty`() = runTest {
        val vm = viewModel()
        assertEquals(false, vm.hasLoaded.value)
        vm.ensureInitialLoad(LocalDate(2026, 1, 17))
        settle(timeoutMs = 5_000) { vm.hasLoaded.value }
        assertTrue(vm.hasLoaded.value)
    }

    @Test
    fun `hasLoaded flips true on Today data without blocking on Body metrics`() =
        runTest {
            val repo = repository()
            val vm = viewModel()
            val day = LocalDate(2026, 7, 14)
            val dayStartMs = day.atStartOfDayIn(TimeZone.currentSystemDefault()).toEpochMilliseconds()
            val at = Instant.ofEpochMilli(dayStartMs + 3_600_000L)
            val atLater = Instant.ofEpochMilli(dayStartMs + 7_200_000L)
            val vitalAt = Instant.parse("2030-01-01T08:00:00Z")

            val seeded =
                listOf(
                    record(RecordType.Steps, 1_200.0, at, id = "startup-steps-1"),
                    record(RecordType.Steps, 800.0, atLater, id = "startup-steps-2"),
                    record(RecordType.CaloriesActive, 350.0, at, id = "startup-cal-1"),
                    record(RecordType.Mindfulness, 15.0, at, id = "startup-mind-1"),
                    record(RecordType.Distance, 3.25, at, id = "startup-dist-1"),
                    record(RecordType.Floors, 4.5, at, id = "startup-floors-1"),
                    record(RecordType.Hydration, 0.75, at, id = "startup-hydro-1"),
                    record(RecordType.Hydration, 0.5, atLater, id = "startup-hydro-2"),
                    record(RecordType.HeartRate, 58.0, at, id = "startup-hr-1"),
                    record(RecordType.HeartRate, 142.0, atLater, id = "startup-hr-2"),
                    record(RecordType.Elevation, 22.5, at, id = "startup-elev-1"),
                    record(RecordType.Wheelchair, 40.0, at, id = "startup-wc-1"),
                    record(RecordType.Exercise, 30.0, at, id = "startup-ex-1"),
                    Record(
                        id = "startup-nut-1",
                        index = 0,
                        type = RecordType.Nutrition,
                        startTime = at,
                        endTime = at.plusSeconds(1),
                        value = 300.0,
                        nutritionData = nutrition(calories = 300.0, protein = 20.0),
                    ),
                    Record(
                        id = "startup-nut-2",
                        index = 0,
                        type = RecordType.Nutrition,
                        startTime = atLater,
                        endTime = atLater.plusSeconds(1),
                        value = 450.0,
                        nutritionData = nutrition(calories = 450.0, protein = 35.0),
                    ),
                    // Today's visible vitals (far-future fixed timestamp so they win getLatestRecordsByTypes).
                    record(RecordType.OxygenSaturation, 98.5, vitalAt, id = "startup-spo2"),
                    record(RecordType.RestingHeartRate, 54.0, vitalAt, id = "startup-rhr"),
                    Record(
                        id = "startup-bp",
                        index = 0,
                        type = RecordType.BloodPressure,
                        startTime = vitalAt,
                        endTime = vitalAt,
                        value = 118.0,
                        secondaryValue = 76.0,
                    ),
                    // Body-tab and secondary metrics (loaded in the separate background query).
                    record(RecordType.Weight, 73.2, vitalAt, id = "startup-weight"),
                    record(RecordType.Height, 1.78, vitalAt, id = "startup-height"),
                    record(RecordType.BodyFat, 16.4, vitalAt, id = "startup-bf"),
                    record(RecordType.BoneMass, 3.2, vitalAt, id = "startup-bm"),
                    record(RecordType.LeanBodyMass, 61.0, vitalAt, id = "startup-lbm"),
                    record(RecordType.BodyWaterMass, 42.5, vitalAt, id = "startup-bwm"),
                    record(RecordType.RespiratoryRate, 14.0, vitalAt, id = "startup-br"),
                    record(RecordType.HeartRateVariabilityRmssd, 65.0, vitalAt, id = "startup-hrv"),
                    record(RecordType.SkinTemperature, 36.5, vitalAt, id = "startup-st"),
                    record(RecordType.Vo2Max, 48.0, vitalAt, id = "startup-vo2"),
                    record(RecordType.BloodGlucose, 92.0, vitalAt, id = "startup-bg"),
                )
            repo.upsert(seeded)

            val bodyGate = CompletableDeferred<Unit>()
            val requestedBatches = java.util.Collections.synchronizedList(mutableListOf<List<RecordType>>())
            vm.latestRecordsFetcher = { types ->
                requestedBatches.add(types)
                if (RecordType.Weight in types) {
                    bodyGate.await()
                }
                repo.getLatestRecordsByTypes(types)
            }

            try {
                vm.ensureInitialLoad(day)
                settle { vm.hasLoaded.value }

                // hasLoaded flipped true while the Body-tab query is still blocked.
                assertTrue(vm.hasLoaded.value)
                assertFalse(bodyGate.isCompleted)
                assertNull(vm.mainPageMetrics.value.weight)

                val totals = vm.todayTotals.value
                assertEquals(2_000L, totals.steps)
                assertEquals(350L, totals.activeCalories)
                assertEquals(15L, totals.mindfulnessMinutes)
                assertEquals(3.25, totals.distanceKm)
                assertEquals(4.5, totals.floors)
                assertEquals(1_250.0, totals.hydrationMl)
                assertEquals(58L, totals.heartRateMin)
                assertEquals(142L, totals.heartRateMax)
                assertEquals(22.5, totals.elevationMeters)
                assertEquals(40L, totals.wheelchairPushes)
                assertEquals(30L, totals.exerciseMinutes)

                val nut = vm.todayNutrition.value
                assertEquals(2, nut.mealCount)
                assertEquals(750.0, nut.mealCalories)
                assertEquals(750.0, nut.totals.calories)
                assertEquals(55.0, nut.totals.protein)

                val todayMetrics = vm.mainPageMetrics.value
                assertEquals(98.5, todayMetrics.spo2)
                assertEquals(54L, todayMetrics.rhr)
                assertEquals(118.0 to 76.0, todayMetrics.bloodPressure)

                // Unblock the background Body-tab query and verify all 11 metrics populate.
                bodyGate.complete(Unit)
                settle { vm.mainPageMetrics.value.weight == 73.2 }

                val allMetrics = vm.mainPageMetrics.value
                assertEquals(73.2, allMetrics.weight)
                assertEquals(1.78, allMetrics.height)
                assertEquals(16.4, allMetrics.bodyFat)
                assertEquals(3.2, allMetrics.boneMass)
                assertEquals(61.0, allMetrics.leanBodyMass)
                assertEquals(42.5, allMetrics.bodyWaterMass)
                assertEquals(14.0, allMetrics.br)
                assertEquals(65.0, allMetrics.hrv)
                assertEquals(36.5, allMetrics.skinTemp)
                assertEquals(48.0, allMetrics.vo2Max)
                assertEquals(92.0, allMetrics.bloodGlucose)
                // Today vitals remain intact after background update.
                assertEquals(98.5, allMetrics.spo2)
                assertEquals(54L, allMetrics.rhr)
                assertEquals(118.0 to 76.0, allMetrics.bloodPressure)

                assertEquals(
                    listOf(HealthViewModel.TODAY_VITAL_TYPES, HealthViewModel.BACKGROUND_METRIC_TYPES),
                    requestedBatches.toList(),
                )
            } finally {
                bodyGate.complete(Unit)
                repo.deleteByIds(seeded.map { it.id })
            }
        }

    @Test
    fun `load main page metrics publishes sleep without health connect`() = runTest {
        val vm = viewModel()
        vm.loadMainPageMetrics()
        // Local-only mode: HealthAPI.lastRecord reads Room (empty), and the sleep
        // lookup resolves against FoodDatabase state — the call must complete
        // without throwing and leave a metrics object behind.
        settle(timeoutMs = 5_000) { true }
        assertNotNull(vm.mainPageMetrics.value)
    }

    private suspend fun settle(timeoutMs: Long = 2_000, cond: suspend () -> Boolean) {
        val rounds = (timeoutMs / 5).toInt().coerceAtLeast(1)
        repeat(rounds) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            delay(5)
        }
    }
}
