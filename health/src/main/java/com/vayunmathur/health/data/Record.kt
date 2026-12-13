package com.vayunmathur.health.data
import androidx.room3.Dao
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Update
import androidx.room3.Delete
import kotlinx.serialization.Serializable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant

/** Kinds of record type. */
enum class RecordType {
    Steps, Wheelchair, Distance, CaloriesTotal, CaloriesActive, CaloriesBasal, Floors, Elevation,
    HeartRate, RestingHeartRate, HeartRateVariabilityRmssd, RespiratoryRate, OxygenSaturation,
    BloodPressure, BloodGlucose, Vo2Max, SkinTemperature,
    Weight, Height, BodyFat, LeanBodyMass, BoneMass, BodyWaterMass,
    Sleep, Mindfulness, Hydration, Nutrition, Exercise
}

/** Immutable value describing nutrition data. */
@Serializable
data class NutritionData(
    val protein: Double = 0.0,
    val carbohydrates: Double = 0.0,
    val fat: Double = 0.0,
    val fiber: Double = 0.0,
    val sugar: Double = 0.0,
    val sodium: Double = 0.0,
    val biotin: Double = 0.0,
    val caffeine: Double = 0.0,
    val calcium: Double = 0.0,
    val chloride: Double = 0.0,
    val cholesterol: Double = 0.0,
    val chromium: Double = 0.0,
    val copper: Double = 0.0,
    val folate: Double = 0.0,
    val folicAcid: Double = 0.0,
    val iodine: Double = 0.0,
    val iron: Double = 0.0,
    val magnesium: Double = 0.0,
    val manganese: Double = 0.0,
    val molybdenum: Double = 0.0,
    val monounsaturatedFat: Double = 0.0,
    val niacin: Double = 0.0,
    val pantothenicAcid: Double = 0.0,
    val phosphorus: Double = 0.0,
    val polyunsaturatedFat: Double = 0.0,
    val potassium: Double = 0.0,
    val riboflavin: Double = 0.0,
    val saturatedFat: Double = 0.0,
    val selenium: Double = 0.0,
    val thiamin: Double = 0.0,
    val transFat: Double = 0.0,
    val unsaturatedFat: Double = 0.0,
    val vitaminA: Double = 0.0,
    val vitaminB12: Double = 0.0,
    val vitaminB6: Double = 0.0,
    val vitaminC: Double = 0.0,
    val vitaminD: Double = 0.0,
    val vitaminE: Double = 0.0,
    val vitaminK: Double = 0.0,
    val zinc: Double = 0.0,
    val calories: Double = 0.0
)

/** Immutable value describing sleep stage. */
@Serializable
data class SleepStage(
    val startTimeMillis: Long,
    val endTimeMillis: Long,
    val stage: Int
)

/** Immutable value describing sleep data. */
@Serializable
data class SleepData(
    val awakeDurationMillis: Long = 0,
    val remDurationMillis: Long = 0,
    val lightDurationMillis: Long = 0,
    val deepDurationMillis: Long = 0,
    val unknownDurationMillis: Long = 0,
    val stagesJson: String? = null
)

/** Immutable value describing exercise segment data. */
@Serializable
data class ExerciseSegmentData(
    val startTimeMillis: Long,
    val endTimeMillis: Long,
    val segmentType: Int,
    val repetitions: Int,
)

/** Immutable value describing exercise lap data. */
@Serializable
data class ExerciseLapData(
    val startTimeMillis: Long,
    val endTimeMillis: Long,
    val lengthMeters: Double?,
)

/** Immutable value describing exercise data. */
@Serializable
data class ExerciseData(
    val exerciseType: Int = 0,
    val title: String? = null,
    val notes: String? = null,
    val segmentsJson: String? = null,
    val lapsJson: String? = null,
    val hasRoute: Boolean = false,
)

/** Immutable value describing record. */
@Entity(indices = [Index(value = ["type", "startTime", "endTime"])])
data class Record(
    val id: String,
    val index : Int, // for multisample records
    val type: RecordType,
    val startTime: Instant,
    val endTime: Instant,
    val value: Double,
    val secondaryValue: Double = 0.0,
    @Embedded(prefix = "nutrition_") val nutritionData: NutritionData? = null,
    @Embedded(prefix = "sleep_") val sleepData: SleepData? = null,
    @Embedded(prefix = "exercise_") val exerciseData: ExerciseData? = null,
    val metadata: String? = null,
    @PrimaryKey val primaryKey: String = "$id-$index",
)

@Dao
// Query surface of the fitness-record tables: one method per query by Room's design.
// Splitting the interface would only move the same method count to more files.
/** Contract for health dao. */
@Suppress("TooManyFunctions")
interface HealthDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(records: List<Record>)

    @Query("DELETE FROM Record WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    // Full replacement per id, in one transaction: a plain upsert only replaces
    // `"$id-$index"` rows present in the batch, so samples removed upstream from a
    // multi-sample record (heart-rate, skin-temperature) would survive as phantoms.
    // Every caller supplies a record's whole sample list, never a partial index.
    @Transaction
    suspend fun replaceRecords(records: List<Record>) {
        if (records.isEmpty()) return
        records.map { it.id }.distinct().chunked(DELETE_CHUNK_SIZE).forEach { deleteByIds(it) }
        upsert(records)
    }

    @Query("SELECT * FROM Record WHERE type = :type ORDER BY startTime DESC")
    fun getRecordsFlow(type: RecordType): Flow<List<Record>>

    @Query("SELECT * FROM Record WHERE type = :type ORDER BY startTime DESC LIMIT 1")
    suspend fun getLastRecord(type: RecordType): Record?

    /**
     * Returns at most one latest record (by `startTime`, breaking ties deterministically on
     * `primaryKey`) for each requested [RecordType] present in the table, in a single query.
     */
    @Query(
        """
        SELECT r.*
        FROM Record r
        INNER JOIN (
            SELECT type, MAX(startTime) AS maxTime
            FROM Record
            WHERE type IN (:types)
            GROUP BY type
        ) latest
            ON r.type = latest.type AND r.startTime = latest.maxTime
        WHERE r.primaryKey = (
            SELECT MAX(r2.primaryKey)
            FROM Record r2
            WHERE r2.type = r.type AND r2.startTime = r.startTime
        )
        """,
    )
    suspend fun getLatestRecordsByTypes(types: List<RecordType>): List<Record>

    @Query(
        "SELECT * FROM Record WHERE type = :type AND startTime >= :startTime AND startTime < :endTime " +
            "ORDER BY startTime DESC LIMIT 1"
    )
    suspend fun getLastRecordInRange(
        type: RecordType,
        startTime: kotlin.time.Instant,
        endTime: kotlin.time.Instant,
    ): Record?

    // Range queries below are half-open on startTime: [startTime, endTime). A record is
    // bucketed by the day/hour its startTime falls in (matching the GROUP BY below), so a
    // point record exactly at midnight belongs only to the new day, and an interval that
    // straddles the range end (e.g. a sleep/exercise/step record crossing midnight) is
    // counted on its start day instead of vanishing from both days (#947). The previous
    // `endTime <= :endTime` containment dropped every straddling record and double-counted
    // midnight point records.
    @Query(
        "SELECT COALESCE(SUM(CASE WHEN :type = 'Nutrition' THEN nutrition_calories ELSE value END), 0.0) " +
            "FROM Record WHERE type = :type AND startTime >= :startTime AND startTime < :endTime"
    )
    fun sumInRange(type: RecordType, startTime: kotlin.time.Instant, endTime: kotlin.time.Instant): Flow<Double>

    /**
     * Single reactive query that computes per-type scalar aggregates (`SUM`, `MIN`, `MAX` of
     * `value`) over the half-open `[startTime, endTime)` window for all requested [types].
     */
    @Query(
        """
        SELECT
            type,
            COALESCE(SUM(value), 0.0) AS totalValue,
            MIN(value) AS minValue,
            MAX(value) AS maxValue
        FROM Record
        WHERE type IN (:types)
          AND startTime >= :startTime
          AND startTime < :endTime
        GROUP BY type
        """,
    )
    fun aggregateByTypeInRange(
        types: List<RecordType>,
        startTime: kotlin.time.Instant,
        endTime: kotlin.time.Instant,
    ): Flow<List<TypeRangeAggregate>>

    /**
     * Single query that returns the summed nutrient totals and meal count over the range
     * as a [NutritionRangeSummary].
     */
    @Query("""
        SELECT
            COALESCE(SUM(nutrition_protein), 0.0) AS protein,
            COALESCE(SUM(nutrition_carbohydrates), 0.0) AS carbohydrates,
            COALESCE(SUM(nutrition_fat), 0.0) AS fat,
            COALESCE(SUM(nutrition_fiber), 0.0) AS fiber,
            COALESCE(SUM(nutrition_sugar), 0.0) AS sugar,
            COALESCE(SUM(nutrition_sodium), 0.0) AS sodium,
            COALESCE(SUM(nutrition_biotin), 0.0) AS biotin,
            COALESCE(SUM(nutrition_caffeine), 0.0) AS caffeine,
            COALESCE(SUM(nutrition_calcium), 0.0) AS calcium,
            COALESCE(SUM(nutrition_chloride), 0.0) AS chloride,
            COALESCE(SUM(nutrition_cholesterol), 0.0) AS cholesterol,
            COALESCE(SUM(nutrition_chromium), 0.0) AS chromium,
            COALESCE(SUM(nutrition_copper), 0.0) AS copper,
            COALESCE(SUM(nutrition_folate), 0.0) AS folate,
            COALESCE(SUM(nutrition_folicAcid), 0.0) AS folicAcid,
            COALESCE(SUM(nutrition_iodine), 0.0) AS iodine,
            COALESCE(SUM(nutrition_iron), 0.0) AS iron,
            COALESCE(SUM(nutrition_magnesium), 0.0) AS magnesium,
            COALESCE(SUM(nutrition_manganese), 0.0) AS manganese,
            COALESCE(SUM(nutrition_molybdenum), 0.0) AS molybdenum,
            COALESCE(SUM(nutrition_monounsaturatedFat), 0.0) AS monounsaturatedFat,
            COALESCE(SUM(nutrition_niacin), 0.0) AS niacin,
            COALESCE(SUM(nutrition_pantothenicAcid), 0.0) AS pantothenicAcid,
            COALESCE(SUM(nutrition_phosphorus), 0.0) AS phosphorus,
            COALESCE(SUM(nutrition_polyunsaturatedFat), 0.0) AS polyunsaturatedFat,
            COALESCE(SUM(nutrition_potassium), 0.0) AS potassium,
            COALESCE(SUM(nutrition_riboflavin), 0.0) AS riboflavin,
            COALESCE(SUM(nutrition_saturatedFat), 0.0) AS saturatedFat,
            COALESCE(SUM(nutrition_selenium), 0.0) AS selenium,
            COALESCE(SUM(nutrition_thiamin), 0.0) AS thiamin,
            COALESCE(SUM(nutrition_transFat), 0.0) AS transFat,
            COALESCE(SUM(nutrition_unsaturatedFat), 0.0) AS unsaturatedFat,
            COALESCE(SUM(nutrition_vitaminA), 0.0) AS vitaminA,
            COALESCE(SUM(nutrition_vitaminB12), 0.0) AS vitaminB12,
            COALESCE(SUM(nutrition_vitaminB6), 0.0) AS vitaminB6,
            COALESCE(SUM(nutrition_vitaminC), 0.0) AS vitaminC,
            COALESCE(SUM(nutrition_vitaminD), 0.0) AS vitaminD,
            COALESCE(SUM(nutrition_vitaminE), 0.0) AS vitaminE,
            COALESCE(SUM(nutrition_vitaminK), 0.0) AS vitaminK,
            COALESCE(SUM(nutrition_zinc), 0.0) AS zinc,
            COALESCE(SUM(nutrition_calories), 0.0) AS calories,
            COUNT(*) AS mealCount
        FROM Record WHERE type = :type AND startTime >= :startTime AND startTime < :endTime
    """)
    fun sumNutritionSummaryInRange(
        type: RecordType,
        startTime: kotlin.time.Instant,
        endTime: kotlin.time.Instant,
    ): Flow<NutritionRangeSummary>

    /**
     * Returns the summed nutrient totals over the range as an [NutritionData].
     * Callers read individual nutrients off the returned object (see `nutrientCatalog`).
     */
    fun sumNutritionInRange(
        type: RecordType,
        startTime: kotlin.time.Instant,
        endTime: kotlin.time.Instant,
    ): Flow<NutritionData> = sumNutritionSummaryInRange(type, startTime, endTime).map { it.totals }
    @Query("SELECT AVG(value) FROM Record WHERE type = :type AND startTime >= :startTime AND startTime < :endTime")
    suspend fun avgInRange(type: RecordType, startTime: kotlin.time.Instant, endTime: kotlin.time.Instant): Double?
    @Query("SELECT COUNT(*) FROM Record WHERE type = :type AND startTime >= :startTime AND startTime < :endTime")
    suspend fun countInRange(type: RecordType, startTime: kotlin.time.Instant, endTime: kotlin.time.Instant): Int
    @Query("SELECT MIN(value) FROM Record WHERE type = :type AND startTime >= :startTime AND startTime < :endTime")
    fun minInRange(type: RecordType, startTime: kotlin.time.Instant, endTime: kotlin.time.Instant): Flow<Double?>
    @Query("SELECT MAX(value) FROM Record WHERE type = :type AND startTime >= :startTime AND startTime < :endTime")
    fun maxInRange(type: RecordType, startTime: kotlin.time.Instant, endTime: kotlin.time.Instant): Flow<Double?>
    @Query("SELECT * FROM Record WHERE type = :type AND startTime >= :startTime AND startTime < :endTime")
    fun getAllInRange(
        type: RecordType,
        startTime: kotlin.time.Instant,
        endTime: kotlin.time.Instant,
    ): Flow<List<Record>>

    @Query("""
    SELECT 
        date(startTime / 1000, 'unixepoch', 'localtime') as day, 
        SUM(value) as totalValue,
        SUM(secondaryValue) as totalValue2 
    FROM Record 
    WHERE type = :type 
      AND startTime >= :startTime 
      AND startTime < :endTime
    GROUP BY day
    ORDER BY day ASC
""")
    suspend fun getDailySums(
        type: RecordType,
        startTime: kotlin.time.Instant,
        endTime: kotlin.time.Instant
    ): List<DailySum>

    @Query("""
    SELECT 
        strftime('%Y-%m-%d %H:00', startTime / 1000, 'unixepoch', 'localtime') AS hourBlock, 
        SUM(value) AS totalValue,
        SUM(secondaryValue) AS totalValue2
    FROM Record 
    WHERE type = :type 
      AND startTime >= :startTime 
      AND startTime < :endTime
    GROUP BY hourBlock
    ORDER BY hourBlock ASC
""")
    suspend fun getHourlySums(
        type: RecordType,
        startTime: Long,
        endTime: Long
    ): List<HourlySum>

    @Query("""
    SELECT 
        date(startTime / 1000, 'unixepoch', 'localtime') as day, 
        AVG(value) as totalValue,
        AVG(secondaryValue) as totalValue2 
    FROM Record 
    WHERE type = :type 
      AND startTime >= :startTime 
      AND startTime < :endTime
    GROUP BY day
    ORDER BY day ASC
""")
    suspend fun getDailyAvgs(
        type: RecordType,
        startTime: kotlin.time.Instant,
        endTime: kotlin.time.Instant
    ): List<DailySum>

    @Query("""
    SELECT 
        strftime('%Y-%m-%d %H:00', startTime / 1000, 'unixepoch', 'localtime') AS hourBlock, 
        AVG(value) AS totalValue,
        AVG(secondaryValue) AS totalValue2
    FROM Record 
    WHERE type = :type 
      AND startTime >= :startTime 
      AND startTime < :endTime
    GROUP BY hourBlock
    ORDER BY hourBlock ASC
""")
    suspend fun getHourlyAvgs(
        type: RecordType,
        startTime: Long,
        endTime: Long
    ): List<HourlySum>

    // Helper data classes to catch query results

    /** Per-type scalar aggregates over a half-open `[startTime, endTime)` range. */
    data class TypeRangeAggregate(
        val type: RecordType,
        val totalValue: Double,
        val minValue: Double,
        val maxValue: Double,
    )

    /** Summed nutrition totals plus meal count over a range, from a single query. */
    data class NutritionRangeSummary(
        @Embedded val totals: NutritionData = NutritionData(),
        val mealCount: Int = 0,
    )

    /** Immutable value describing daily sum. */
    data class DailySum(
        val day: String, // Format: YYYY-MM-DD
        val totalValue: Double,
        val totalValue2: Double
    )
    /** Immutable value describing hourly sum. */
    data class HourlySum(
        val hourBlock: String, // Format: 2026-03-03 15:00
        val totalValue: Double,
        val totalValue2: Double
    )

    // Food Logger Methods
    // Non-deleting upserts (IGNORE + UPDATE) rather than REPLACE: in SQLite,
    // INSERT OR REPLACE deletes the existing row before inserting, which both
    // fails with SQLiteConstraintException on RecipeIngredient's ON DELETE
    // RESTRICT FKs and silently wipes sibling ServingUnits via ON DELETE CASCADE.
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIngredientIgnore(ingredient: Ingredient): Long

    @Transaction
    suspend fun insertIngredient(ingredient: Ingredient) {
        if (insertIngredientIgnore(ingredient) == -1L) {
            updateIngredient(ingredient)
        }
    }

    @Update
    suspend fun updateIngredient(ingredient: Ingredient)

    @Delete
    suspend fun deleteIngredient(ingredient: Ingredient)

    @Query("SELECT * FROM Ingredient ORDER BY originalName ASC")
    fun getAllIngredientsFlow(): Flow<List<Ingredient>>

    @Query("SELECT * FROM Ingredient WHERE isRecipe = 1 ORDER BY originalName ASC")
    fun getIngredientsAsRecipesFlow(): Flow<List<Ingredient>>

    @Query("SELECT * FROM Ingredient WHERE id = :id")
    suspend fun getIngredient(id: String): Ingredient?

    @Query(
        "SELECT * FROM Ingredient WHERE originalName LIKE '%' || :query || '%' " +
            "OR customName LIKE '%' || :query || '%'"
    )
    suspend fun searchIngredients(query: String): List<Ingredient>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRecipeIgnore(recipe: Recipe): Long

    @Transaction
    suspend fun insertRecipe(recipe: Recipe) {
        if (insertRecipeIgnore(recipe) == -1L) {
            updateRecipe(recipe)
        }
    }

    @Update
    suspend fun updateRecipe(recipe: Recipe)

    @Delete
    suspend fun deleteRecipe(recipe: Recipe)

    @Query("SELECT * FROM Recipe ORDER BY name ASC")
    fun getAllRecipesFlow(): Flow<List<Recipe>>

    @Query("SELECT * FROM Recipe WHERE id = :id")
    suspend fun getRecipe(id: String): Recipe?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertServingUnitIgnore(unit: ServingUnit): Long

    @Update
    suspend fun updateServingUnit(unit: ServingUnit)

    @Transaction
    suspend fun insertServingUnit(unit: ServingUnit) {
        if (insertServingUnitIgnore(unit) == -1L) {
            updateServingUnit(unit)
        }
    }

    @Delete
    suspend fun deleteServingUnit(unit: ServingUnit)

    @Query("SELECT * FROM ServingUnit WHERE ingredientId = :ingredientId")
    suspend fun getUnitsForIngredient(ingredientId: String): List<ServingUnit>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRecipeIngredient(recipeIngredient: RecipeIngredient)

    @Delete
    suspend fun deleteRecipeIngredient(recipeIngredient: RecipeIngredient)

    @Query("DELETE FROM RecipeIngredient WHERE recipeId = :recipeId")
    suspend fun deleteIngredientsForRecipe(recipeId: String)

    @Query("SELECT * FROM RecipeIngredient WHERE recipeId = :recipeId")
    suspend fun getIngredientsForRecipe(recipeId: String): List<RecipeIngredient>

    /**
     * Atomically creates or updates a recipe and replaces its ingredient links.
     * Existing ingredients and serving units are inserted with IGNORE so shared
     * rows are never deleted (avoiding FK RESTRICT crashes, CASCADE unit loss,
     * and clobbering local customName/isRecipe fields).
     */
    @Transaction
    suspend fun saveRecipe(
        recipe: Recipe,
        ingredients: List<Ingredient>,
        units: List<ServingUnit>,
        recipeIngredients: List<RecipeIngredient>,
    ) {
        insertRecipe(recipe)
        deleteIngredientsForRecipe(recipe.id)
        ingredients.forEach { insertIngredientIgnore(it) }
        units.forEach { insertServingUnitIgnore(it) }
        recipeIngredients.forEach { insertRecipeIngredient(it) }
    }

    companion object {
        internal const val DELETE_CHUNK_SIZE = 500
    }
}
