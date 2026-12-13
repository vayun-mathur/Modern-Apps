package com.vayunmathur.health.data

import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * DAO tests for the fitness-record and food tables: [HealthDao] against an
 * in-memory [HealthDatabase].
 *
 * These pin the query contracts the dashboard depends on: point-in-time
 * reads, range sums and averages feeding the charts, the day/hour bucket
 * groupings, and the recipe/ingredient CRUD behind the food logger.
 */
@RunWith(RobolectricTestRunner::class)
class HealthDaoTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val db: HealthDatabase = Room.inMemoryDatabaseBuilder(context, HealthDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private val dao = db.healthDao()

    @AfterTest
    fun closeDb() {
        db.close()
    }

    private fun record(
        id: String,
        type: RecordType = RecordType.Steps,
        startMillis: Long = 1_000L,
        endMillis: Long = 2_000L,
        value: Double = 100.0,
        secondary: Double = 0.0,
    ) = Record(
        id = id,
        index = 0,
        type = type,
        startTime = java.time.Instant.ofEpochMilli(startMillis),
        endTime = java.time.Instant.ofEpochMilli(endMillis),
        value = value,
        secondaryValue = secondary,
    )

    private fun range() = kotlin.time.Instant.fromEpochMilliseconds(0) to
        kotlin.time.Instant.fromEpochMilliseconds(10_000L)

    // --- Records -----------------------------------------------------------------

    @Test
    fun `upsert replaces and deleteByIds removes`() = runTest {
        dao.upsert(listOf(record("r1", value = 1.0)))
        dao.upsert(listOf(record("r1", value = 2.0)))
        val (start, end) = range()
        assertEquals(2.0, dao.sumInRange(RecordType.Steps, start, end).first())
        dao.deleteByIds(listOf("r1"))
        assertEquals(0.0, dao.sumInRange(RecordType.Steps, start, end).first())
    }

    @Test
    fun `replaceRecords drops samples removed from a multi-sample record`() = runTest {
        fun sample(id: String, index: Int, value: Double, type: RecordType = RecordType.HeartRate) =
            record(id, type = type, value = value)
                .copy(index = index, primaryKey = "$id-$index")
        dao.replaceRecords(
            listOf(sample("hr", 0, 60.0), sample("hr", 1, 90.0), sample("hr", 2, 120.0))
        )
        // Same record updated upstream down to one sample, plus an unrelated record.
        dao.replaceRecords(
            listOf(sample("hr", 0, 70.0), sample("steps", 0, 500.0, RecordType.Steps))
        )
        val (start, end) = range()
        assertEquals(
            listOf(70.0),
            dao.getAllInRange(RecordType.HeartRate, start, end).first().map { it.value },
        )
        assertEquals(
            listOf(500.0),
            dao.getAllInRange(RecordType.Steps, start, end).first().map { it.value },
        )
    }

    @Test
    fun `getLastRecord returns the latest by start time`() = runTest {
        dao.upsert(listOf(record("old", startMillis = 1_000L), record("new", startMillis = 5_000L)))
        assertEquals("new", dao.getLastRecord(RecordType.Steps)?.id)
        assertNull(dao.getLastRecord(RecordType.Sleep))
    }

    @Test
    fun `getRecordsFlow orders newest first`() = runTest {
        dao.upsert(listOf(record("a", startMillis = 1_000L), record("b", startMillis = 3_000L)))
        val ids = dao.getRecordsFlow(RecordType.Steps).first().map { it.id }
        assertEquals(listOf("b", "a"), ids)
    }

    @Test
    fun `sumInRange only counts the window`() = runTest {
        dao.upsert(
            listOf(
                record("in1", startMillis = 1_000L, endMillis = 2_000L, value = 10.0),
                record("in2", startMillis = 3_000L, endMillis = 4_000L, value = 20.0),
                // Starts after the window: excluded by the start bound.
                record("out", startMillis = 50_000L, endMillis = 51_000L, value = 100.0),
            )
        )
        val (start, end) = range()
        assertEquals(30.0, dao.sumInRange(RecordType.Steps, start, end).first())
    }

    @Test
    fun `sumInRange counts a straddling interval on its start day - 947`() = runTest {
        // Interval crossing the range end (e.g. steps/sleep/exercise over midnight)
        // used to vanish from both days under `endTime <= :endTime` containment (#947).
        dao.upsert(
            listOf(record("straddle", startMillis = 5_000L, endMillis = 50_000L, value = 100.0))
        )
        val (start, end) = range()
        assertEquals(100.0, dao.sumInRange(RecordType.Steps, start, end).first())
        // ...and is not counted again by the following window (its start is before it).
        val next = dao.sumInRange(
            RecordType.Steps,
            kotlin.time.Instant.fromEpochMilliseconds(10_000L),
            kotlin.time.Instant.fromEpochMilliseconds(60_000L),
        ).first()
        assertEquals(0.0, next)
    }

    @Test
    fun `midnight point record belongs only to the new day - 947`() = runTest {
        dao.upsert(
            listOf(record("midnight", startMillis = 10_000L, endMillis = 10_000L, value = 42.0))
        )
        val before = dao.sumInRange(
            RecordType.Steps,
            kotlin.time.Instant.fromEpochMilliseconds(0),
            kotlin.time.Instant.fromEpochMilliseconds(10_000L),
        ).first()
        val after = dao.sumInRange(
            RecordType.Steps,
            kotlin.time.Instant.fromEpochMilliseconds(10_000L),
            kotlin.time.Instant.fromEpochMilliseconds(20_000L),
        ).first()
        assertEquals(0.0, before)
        assertEquals(42.0, after)
        val inDay = dao.getAllInRange(
            RecordType.Steps,
            kotlin.time.Instant.fromEpochMilliseconds(10_000L),
            kotlin.time.Instant.fromEpochMilliseconds(20_000L),
        ).first().map { it.id }
        assertEquals(listOf("midnight"), inDay)
    }

    @Test
    fun `nutrition sums read the calories column`() = runTest {
        val nutrition = record("n1", type = RecordType.Nutrition, value = 999.0)
            .copy(nutritionData = NutritionData(protein = 10.0, calories = 250.0))
        dao.upsert(listOf(nutrition))
        val (start, end) = range()
        // Nutrition sums the nutrition_calories column, not value.
        assertEquals(250.0, dao.sumInRange(RecordType.Nutrition, start, end).first())
        val totals = dao.sumNutritionInRange(RecordType.Nutrition, start, end).first()
        assertEquals(10.0, totals.protein)
        assertEquals(250.0, totals.calories)
        assertEquals(0.0, totals.fat)
    }

    @Test
    fun `min and max read the window`() = runTest {
        dao.upsert(
            listOf(
                record("a", startMillis = 1_000L, endMillis = 2_000L, value = 5.0),
                record("b", startMillis = 3_000L, endMillis = 4_000L, value = 15.0),
            )
        )
        val (start, end) = range()
        assertEquals(5.0, dao.minInRange(RecordType.Steps, start, end).first())
        assertEquals(15.0, dao.maxInRange(RecordType.Steps, start, end).first())
        assertNull(dao.minInRange(RecordType.Sleep, start, end).first())
        assertNull(dao.maxInRange(RecordType.Sleep, start, end).first())
    }

    @Test
    fun `getAllInRange returns the window contents`() = runTest {
        dao.upsert(
            listOf(
                record("a", startMillis = 1_000L, endMillis = 2_000L),
                record("b", startMillis = 30_000L, endMillis = 31_000L),
            )
        )
        val (start, end) = range()
        assertEquals(listOf("a"), dao.getAllInRange(RecordType.Steps, start, end).first().map { it.id })
    }

    @Test
    fun `daily sums group by calendar day`() = runTest {
        // Two records on consecutive UTC days (epoch millis chosen to straddle midnight UTC).
        val dayMs = 86_400_000L
        dao.upsert(
            listOf(
                record("d1", startMillis = dayMs + 1_000L, endMillis = dayMs + 2_000L, value = 10.0),
                record("d2", startMillis = 2 * dayMs + 1_000L, endMillis = 2 * dayMs + 2_000L, value = 20.0),
            )
        )
        val sums = dao.getDailySums(
            RecordType.Steps,
            kotlin.time.Instant.fromEpochMilliseconds(0),
            kotlin.time.Instant.fromEpochMilliseconds(3 * dayMs),
        )
        assertEquals(2, sums.size)
        assertEquals(10.0, sums[0].totalValue)
        assertEquals(20.0, sums[1].totalValue)
        assertTrue(sums[0].day < sums[1].day)
    }

    @Test
    fun `daily avgs average within the day`() = runTest {
        val dayMs = 86_400_000L
        dao.upsert(
            listOf(
                record("a", startMillis = dayMs + 1_000L, endMillis = dayMs + 2_000L, value = 10.0),
                record("b", startMillis = dayMs + 3_000L, endMillis = dayMs + 4_000L, value = 30.0),
            )
        )
        val avgs = dao.getDailyAvgs(
            RecordType.Steps,
            kotlin.time.Instant.fromEpochMilliseconds(0),
            kotlin.time.Instant.fromEpochMilliseconds(2 * dayMs),
        )
        assertEquals(1, avgs.size)
        assertEquals(20.0, avgs[0].totalValue)
    }

    @Test
    fun `hourly sums and avgs bucket by hour`() = runTest {
        val hourMs = 3_600_000L
        dao.upsert(
            listOf(
                record("a", startMillis = hourMs + 1_000L, endMillis = hourMs + 2_000L, value = 10.0),
                record("b", startMillis = hourMs + 3_000L, endMillis = hourMs + 4_000L, value = 30.0),
                record(
                    "c", startMillis = 2 * hourMs + 1_000L, endMillis = 2 * hourMs + 2_000L,
                    value = 50.0,
                ),
            )
        )
        val sums = dao.getHourlySums(RecordType.Steps, 0L, 3 * hourMs)
        assertEquals(2, sums.size)
        assertEquals(40.0, sums[0].totalValue)
        assertEquals(50.0, sums[1].totalValue)
        val avgs = dao.getHourlyAvgs(RecordType.Steps, 0L, 3 * hourMs)
        assertEquals(2, avgs.size)
        assertEquals(20.0, avgs[0].totalValue)
        assertEquals(50.0, avgs[1].totalValue)
    }

    // --- Ingredients and recipes ---------------------------------------------------

    @Test
    fun `ingredient crud and search`() = runTest {
        val ingredient = Ingredient(
            id = "i1", originalName = "Whole milk", nutritionData = NutritionData(calories = 60.0)
        )
        dao.insertIngredient(ingredient)
        assertEquals("i1", dao.getIngredient("i1")?.id)
        dao.updateIngredient(ingredient.copy(customName = "Milk"))
        assertEquals("Milk", dao.getIngredient("i1")?.displayName)
        assertEquals(1, dao.searchIngredients("milk").size)
        assertEquals(0, dao.searchIngredients("quinoa").size)
        assertEquals(1, dao.getAllIngredientsFlow().first().size)
        dao.deleteIngredient(ingredient)
        assertNull(dao.getIngredient("i1"))
    }

    @Test
    fun `recipes surface only when flagged`() = runTest {
        dao.insertIngredient(
            Ingredient(id = "plain", originalName = "Salt", nutritionData = NutritionData())
        )
        dao.insertIngredient(
            Ingredient(
                id = "rec", originalName = "Pancakes", isRecipe = true,
                nutritionData = NutritionData(),
            )
        )
        assertEquals(2, dao.getAllIngredientsFlow().first().size)
        assertEquals(listOf("rec"), dao.getIngredientsAsRecipesFlow().first().map { it.id })
    }

    @Test
    fun `recipe crud and serving units`() = runTest {
        val recipeId = "recipe-1"
        dao.insertRecipe(Recipe(id = recipeId, name = "Salad"))
        assertEquals("Salad", dao.getRecipe(recipeId)?.name)
        dao.updateRecipe(Recipe(id = recipeId, name = "Big salad"))
        assertEquals("Big salad", dao.getRecipe(recipeId)?.name)
        assertEquals(1, dao.getAllRecipesFlow().first().size)

        dao.insertIngredient(
            Ingredient(id = "i1", originalName = "Tomato", nutritionData = NutritionData())
        )
        val unit = ServingUnit(id = "u1", ingredientId = "i1", name = "Cup", grams = 150.0)
        dao.insertServingUnit(unit)
        assertEquals(listOf(unit), dao.getUnitsForIngredient("i1"))

        dao.insertRecipeIngredient(
            RecipeIngredient(id = "ri1", recipeId = recipeId, ingredientId = "i1", quantity = 2.0, unitId = "u1")
        )
        val rows = dao.getIngredientsForRecipe(recipeId)
        assertEquals(1, rows.size)
        assertEquals(2.0, rows[0].quantity)
        dao.deleteRecipeIngredient(rows[0])
        assertTrue(dao.getIngredientsForRecipe(recipeId).isEmpty())

        dao.deleteServingUnit(unit)
        assertTrue(dao.getUnitsForIngredient("i1").isEmpty())
        dao.deleteRecipe(Recipe(id = recipeId, name = "Big salad"))
        assertNull(dao.getRecipe(recipeId))
    }

    @Test
    fun `re-inserting a referenced ingredient preserves serving units and avoids FK restrict`() = runTest {
        val ingredient = Ingredient(
            id = "shared-ing",
            originalName = "Olive Oil",
            customName = "EVOO",
            isRecipe = true,
            nutritionData = NutritionData(calories = 884.0),
        )
        val unitTbsp = ServingUnit(id = "u-tbsp", ingredientId = "shared-ing", name = "Tbsp", grams = 14.0)
        val unitCup = ServingUnit(id = "u-cup", ingredientId = "shared-ing", name = "Cup", grams = 216.0)
        dao.insertIngredient(ingredient)
        dao.insertServingUnit(unitTbsp)
        dao.insertServingUnit(unitCup)
        dao.insertRecipe(Recipe(id = "r-1", name = "Dressing"))
        dao.insertRecipeIngredient(
            RecipeIngredient(id = "ri-1", recipeId = "r-1", ingredientId = "shared-ing", quantity = 2.0, unitId = "u-tbsp")
        )

        // Updating via insertIngredient must not DELETE+INSERT (which would crash on FK RESTRICT
        // and cascade-delete sibling ServingUnits).
        dao.insertIngredient(ingredient.copy(customName = "Extra Virgin Olive Oil"))
        assertEquals("Extra Virgin Olive Oil", dao.getIngredient("shared-ing")?.customName)
        assertEquals(setOf("u-tbsp", "u-cup"), dao.getUnitsForIngredient("shared-ing").map { it.id }.toSet())

        // Saving a second recipe that shares the same ingredient and serving unit must succeed
        // and keep the first recipe, sibling units, and local customName/isRecipe intact.
        val remoteCopy = Ingredient(
            id = "shared-ing",
            originalName = "Olive Oil",
            customName = null,
            isRecipe = false,
            nutritionData = NutritionData(calories = 884.0),
        )
        dao.saveRecipe(
            recipe = Recipe(id = "r-2", name = "Marinade"),
            ingredients = listOf(remoteCopy),
            units = listOf(unitTbsp),
            recipeIngredients = listOf(
                RecipeIngredient(id = "ri-2", recipeId = "r-2", ingredientId = "shared-ing", quantity = 1.0, unitId = "u-tbsp")
            ),
        )
        assertEquals(1, dao.getIngredientsForRecipe("r-1").size)
        assertEquals(1, dao.getIngredientsForRecipe("r-2").size)
        assertEquals(setOf("u-tbsp", "u-cup"), dao.getUnitsForIngredient("shared-ing").map { it.id }.toSet())
        assertEquals("Extra Virgin Olive Oil", dao.getIngredient("shared-ing")?.customName)
        assertTrue(dao.getIngredient("shared-ing")?.isRecipe == true)
    }

    @Test
    fun `getLastRecordInRange ignores records outside window and replaceRecords chunks large batches`() = runTest {
        dao.upsert(
            listOf(
                record("in-old", startMillis = 2_000L, endMillis = 3_000L, value = 10.0),
                record("in-new", startMillis = 7_000L, endMillis = 8_000L, value = 42.0),
                record("future", startMillis = 50_000L, endMillis = 51_000L, value = 99.0),
            )
        )
        val (start, end) = range()
        assertEquals("in-new", dao.getLastRecordInRange(RecordType.Steps, start, end)?.id)

        // >1000 distinct ids exceed the classic 999 SQLite variable limit unless chunked.
        val largeBatch = (1..1_200).map { i ->
            record("batch-$i", type = RecordType.Distance, startMillis = i.toLong(), endMillis = i.toLong() + 1, value = 1.0)
        }
        dao.replaceRecords(largeBatch)
        assertEquals(1_200, dao.countInRange(RecordType.Distance, kotlin.time.Instant.fromEpochMilliseconds(0), kotlin.time.Instant.fromEpochMilliseconds(2_000)))
    }

    @Test
    fun `aggregateByTypeInRange groups sums mins and maxes per type in half-open window`() =
        runTest {
            dao.upsert(
                listOf(
                    record("s1", type = RecordType.Steps, startMillis = 1_000L, endMillis = 2_000L, value = 1_200.0),
                    record("s2", type = RecordType.Steps, startMillis = 5_000L, endMillis = 50_000L, value = 800.0),
                    // Exact end boundary excluded by half-open [start, end).
                    record("s-end", type = RecordType.Steps, startMillis = 10_000L, endMillis = 10_000L, value = 999.0),
                    record("hr1", type = RecordType.HeartRate, startMillis = 1_000L, endMillis = 1_000L, value = 52.0),
                    record("hr2", type = RecordType.HeartRate, startMillis = 2_000L, endMillis = 2_000L, value = 78.0),
                    record("hr3", type = RecordType.HeartRate, startMillis = 3_000L, endMillis = 3_000L, value = 144.0),
                    record("hy1", type = RecordType.Hydration, startMillis = 1_500L, endMillis = 1_600L, value = 0.5),
                    record("hy2", type = RecordType.Hydration, startMillis = 4_500L, endMillis = 4_600L, value = 1.25),
                    // Unrequested type inside the window must not be returned.
                    record("w1", type = RecordType.Weight, startMillis = 2_000L, endMillis = 2_000L, value = 70.0),
                ),
            )
            val (start, end) = range()
            val types = listOf(RecordType.Steps, RecordType.HeartRate, RecordType.Hydration, RecordType.Floors)
            val byType = dao.aggregateByTypeInRange(types, start, end).first().associateBy { it.type }

            assertEquals(setOf(RecordType.Steps, RecordType.HeartRate, RecordType.Hydration), byType.keys)
            assertEquals(2_000.0, byType.getValue(RecordType.Steps).totalValue)
            assertEquals(52.0, byType.getValue(RecordType.HeartRate).minValue)
            assertEquals(144.0, byType.getValue(RecordType.HeartRate).maxValue)
            assertEquals(1.75, byType.getValue(RecordType.Hydration).totalValue)
            assertNull(byType[RecordType.Floors])

            // Reactive flow picks up newly inserted types in the window.
            val floorRow =
                record("f1", type = RecordType.Floors, startMillis = 2_500L, endMillis = 2_600L, value = 3.0)
            dao.upsert(listOf(floorRow))
            val updated = dao.aggregateByTypeInRange(types, start, end).first().associateBy { it.type }
            assertEquals(3.0, updated.getValue(RecordType.Floors).totalValue)
        }

    @Test
    fun `sumNutritionSummaryInRange returns nutrient totals and meal count in one query`() =
        runTest {
            val (start, end) = range()
            val empty = dao.sumNutritionSummaryInRange(RecordType.Nutrition, start, end).first()
            assertEquals(0, empty.mealCount)
            assertEquals(NutritionData(), empty.totals)

            dao.upsert(
                listOf(
                    record("n1", type = RecordType.Nutrition, startMillis = 1_000L, endMillis = 1_001L, value = 300.0)
                        .copy(nutritionData = NutritionData(protein = 20.0, iron = 3.5, calories = 300.0)),
                    record("n2", type = RecordType.Nutrition, startMillis = 4_000L, endMillis = 4_001L, value = 450.0)
                        .copy(nutritionData = NutritionData(protein = 35.0, iron = 1.5, calories = 450.0)),
                    // Outside window: excluded.
                    record("n3", type = RecordType.Nutrition, startMillis = 10_000L, endMillis = 10_001L, value = 900.0)
                        .copy(nutritionData = NutritionData(protein = 50.0, calories = 900.0)),
                    // Different type inside window: excluded.
                    record("s1", type = RecordType.Steps, startMillis = 2_000L, endMillis = 2_001L, value = 500.0),
                ),
            )

            val summary = dao.sumNutritionSummaryInRange(RecordType.Nutrition, start, end).first()
            assertEquals(2, summary.mealCount)
            assertEquals(750.0, summary.totals.calories)
            assertEquals(55.0, summary.totals.protein)
            assertEquals(5.0, summary.totals.iron)
            assertEquals(0.0, summary.totals.fat)
        }

    @Test
    fun `getLatestRecordsByTypes returns one latest record per requested type with deterministic ties`() =
        runTest {
            val bpOld =
                record("bp-old", type = RecordType.BloodPressure, startMillis = 2_000L, value = 124.0, secondary = 82.0)
            val bpNew =
                record("bp-new", type = RecordType.BloodPressure, startMillis = 6_000L, value = 118.0, secondary = 76.0)
            dao.upsert(
                listOf(
                    record("w-old", type = RecordType.Weight, startMillis = 1_000L, value = 70.0),
                    record("w-new", type = RecordType.Weight, startMillis = 5_000L, value = 72.5),
                    bpOld,
                    bpNew,
                    // Tie on startTime: must return exactly one row, breaking ties on primaryKey.
                    record("spo2-a", type = RecordType.OxygenSaturation, startMillis = 4_000L, value = 97.0),
                    record("spo2-b", type = RecordType.OxygenSaturation, startMillis = 4_000L, value = 98.5),
                    // Unrequested type: excluded.
                    record("steps-1", type = RecordType.Steps, startMillis = 9_000L, value = 5_000.0),
                ),
            )

            val requested =
                listOf(
                    RecordType.Weight,
                    RecordType.BloodPressure,
                    RecordType.OxygenSaturation,
                    RecordType.Height,
                )
            val latest = dao.getLatestRecordsByTypes(requested)
            assertEquals(3, latest.size)
            val byType = latest.associateBy { it.type }
            assertEquals("w-new", byType.getValue(RecordType.Weight).id)
            assertEquals(72.5, byType.getValue(RecordType.Weight).value)
            assertEquals("bp-new", byType.getValue(RecordType.BloodPressure).id)
            assertEquals(118.0, byType.getValue(RecordType.BloodPressure).value)
            assertEquals(76.0, byType.getValue(RecordType.BloodPressure).secondaryValue)
            assertEquals("spo2-b", byType.getValue(RecordType.OxygenSaturation).id)
            assertEquals(98.5, byType.getValue(RecordType.OxygenSaturation).value)
            assertNull(byType[RecordType.Height])
        }
}
