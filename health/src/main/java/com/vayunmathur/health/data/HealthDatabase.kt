package com.vayunmathur.health.data

import android.content.Context
import androidx.room3.ColumnTypeConverters
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import androidx.sqlite.execSQL
import com.vayunmathur.library.util.DatabaseHelper

/** On-disk name of the [HealthDatabase] file (the [com.vayunmathur.library.room.RoomRepository] default). */
const val DB_NAME = "passwords-db"

/** Backup config shared by [com.vayunmathur.health.platform.AppBackupAgent]. */
fun healthDbConfigs(context: Context): List<Pair<String, String>> =
    listOf(DB_NAME to DatabaseHelper(context).getPassphraseOrEmpty())

@Database(
    entities = [
        Record::class, Ingredient::class, Recipe::class, ServingUnit::class, RecipeIngredient::class,
        VaccinationEntry::class, MedicationEntry::class, MedicalAttachment::class,
        AllergyEntry::class, ConditionEntry::class,
        LabResultEntry::class, HealthProfile::class, ProfileAnswer::class, DoseEvent::class,
        DeletedMedicalResource::class, PendingMirror::class,
        LabDocument::class, LabTestCatalogEntry::class,
    ],
    version = 14,
    exportSchema = true
)
/** Health Database: a room database implementation for health database. */
@ColumnTypeConverters(Converters::class)
abstract class HealthDatabase : RoomDatabase() {
    abstract fun healthDao(): HealthDao
    abstract fun medicalDao(): MedicalDao

    /** Shared constants and helpers for HealthDatabase. */
    companion object : com.vayunmathur.library.util.DatabaseMigrations {
        override val migrations = listOf(
            // v1 -> v2 (reconstructed): nutrition columns + the type/time index.
            // The first shipped version, from commit 74d509796, had a record
            // with only an id, an index, a type, start and end times, a value,
            // a secondary value and a primary key. Commit 51de2c18a then
            // embedded the nutrition data (every field except calories) and
            // 4af82b094 added the index over type and start/end times,
            // both WITHOUT a version bump, and b091920a9 jumped straight
            // to version = 3 - version 2 was never committed or shipped. This
            // step assigns the nutrition+index half of that diff to 1->2. The
            // table is recreated (copying only the v1-guaranteed columns) so a
            // v1 file that already carries the unversioned nutrition columns
            // does not die on a duplicate-column ALTER; those columns restart
            // NULL, as they do for a plain v1 file.
            Migration(1, 2) {
                it.execSQL(
                    "CREATE TABLE IF NOT EXISTS `Record_new` (`id` TEXT NOT NULL, `index` INTEGER NOT NULL, " +
                        "`type` TEXT NOT NULL, `startTime` INTEGER NOT NULL, `endTime` INTEGER NOT NULL, " +
                        "`value` REAL NOT NULL, `secondaryValue` REAL NOT NULL, `primaryKey` TEXT NOT NULL, " +
                        "PRIMARY KEY(`primaryKey`))"
                )
                listOf(
                    "protein", "carbohydrates", "fat", "fiber", "sugar", "sodium", "biotin", "caffeine",
                    "calcium", "chloride", "cholesterol", "chromium", "copper", "folate", "folicAcid",
                    "iodine", "iron", "magnesium", "manganese", "molybdenum", "monounsaturatedFat",
                    "niacin", "pantothenicAcid", "phosphorus", "polyunsaturatedFat", "potassium",
                    "riboflavin", "saturatedFat", "selenium", "thiamin", "transFat", "unsaturatedFat",
                    "vitaminA", "vitaminB12", "vitaminB6", "vitaminC", "vitaminD", "vitaminE",
                    "vitaminK", "zinc",
                ).forEach { field -> it.execSQL("ALTER TABLE `Record_new` ADD COLUMN `nutrition_$field` REAL") }
                it.execSQL(
                    "INSERT INTO `Record_new` (`id`, `index`, `type`, `startTime`, `endTime`, `value`, " +
                        "`secondaryValue`, `primaryKey`) SELECT `id`, `index`, `type`, `startTime`, " +
                        "`endTime`, `value`, `secondaryValue`, `primaryKey` FROM `Record`"
                )
                it.execSQL("DROP TABLE IF EXISTS `Record`")
                it.execSQL("ALTER TABLE `Record_new` RENAME TO `Record`")
                it.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_Record_type_startTime_endTime` " +
                        "ON `Record` (`type`, `startTime`, `endTime`)"
                )
            },
            // v2 -> v3 (reconstructed): the rest of b091920a9's 1->3 diff -
            // nutrition_calories, Record.metadata, and the four food-logging
            // tables (Ingredient/Recipe/ServingUnit/RecipeIngredient, with
            // their foreign keys and indices) exactly as created at v3.
            Migration(2, 3) {
                it.execSQL("ALTER TABLE Record ADD COLUMN nutrition_calories REAL")
                it.execSQL("ALTER TABLE Record ADD COLUMN metadata TEXT")
                val nutrition = listOf(
                    "protein", "carbohydrates", "fat", "fiber", "sugar", "sodium", "biotin", "caffeine",
                    "calcium", "chloride", "cholesterol", "chromium", "copper", "folate", "folicAcid",
                    "iodine", "iron", "magnesium", "manganese", "molybdenum", "monounsaturatedFat",
                    "niacin", "pantothenicAcid", "phosphorus", "polyunsaturatedFat", "potassium",
                    "riboflavin", "saturatedFat", "selenium", "thiamin", "transFat", "unsaturatedFat",
                    "vitaminA", "vitaminB12", "vitaminB6", "vitaminC", "vitaminD", "vitaminE",
                    "vitaminK", "zinc", "calories",
                ).joinToString(", ") { field -> "`nutrition_$field` REAL NOT NULL" }
                it.execSQL(
                    "CREATE TABLE IF NOT EXISTS `Ingredient` (`id` TEXT NOT NULL, `originalName` TEXT NOT NULL, " +
                        "`customName` TEXT, `isRecipe` INTEGER NOT NULL, $nutrition, PRIMARY KEY(`id`))"
                )
                it.execSQL(
                    "CREATE TABLE IF NOT EXISTS `Recipe` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "PRIMARY KEY(`id`))"
                )
                it.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ServingUnit` (`id` TEXT NOT NULL, `ingredientId` TEXT, " +
                        "`recipeId` TEXT, `name` TEXT NOT NULL, `grams` REAL NOT NULL, PRIMARY KEY(`id`), " +
                        "FOREIGN KEY(`ingredientId`) REFERENCES `Ingredient`(`id`) ON UPDATE NO ACTION " +
                        "ON DELETE CASCADE , FOREIGN KEY(`recipeId`) REFERENCES `Recipe`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                it.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_ServingUnit_ingredientId` ON `ServingUnit` (`ingredientId`)"
                )
                it.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_ServingUnit_recipeId` ON `ServingUnit` (`recipeId`)"
                )
                it.execSQL(
                    "CREATE TABLE IF NOT EXISTS `RecipeIngredient` (`id` TEXT NOT NULL, `recipeId` TEXT NOT NULL, " +
                        "`ingredientId` TEXT NOT NULL, `quantity` REAL NOT NULL, `unitId` TEXT NOT NULL, " +
                        "PRIMARY KEY(`id`), FOREIGN KEY(`recipeId`) REFERENCES `Recipe`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`ingredientId`) " +
                        "REFERENCES `Ingredient`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , " +
                        "FOREIGN KEY(`unitId`) REFERENCES `ServingUnit`(`id`) ON UPDATE NO ACTION " +
                        "ON DELETE RESTRICT )"
                )
                it.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_RecipeIngredient_recipeId` " +
                        "ON `RecipeIngredient` (`recipeId`)"
                )
                it.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_RecipeIngredient_ingredientId` " +
                        "ON `RecipeIngredient` (`ingredientId`)"
                )
                it.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_RecipeIngredient_unitId` ON `RecipeIngredient` (`unitId`)"
                )
            },
            // v3 -> v4 (reconstructed): a86f12f81 ("health: fix sleep page
            // layout", version 3 -> 4) embedded SleepData in Record. The
            // embedded object is nullable, so every sleep column is nullable.
            Migration(3, 4) {
                listOf(
                    "awakeDurationMillis" to "INTEGER", "remDurationMillis" to "INTEGER",
                    "lightDurationMillis" to "INTEGER", "deepDurationMillis" to "INTEGER",
                    "unknownDurationMillis" to "INTEGER", "stagesJson" to "TEXT",
                ).forEach { (field, type) ->
                    it.execSQL("ALTER TABLE Record ADD COLUMN `sleep_$field` $type")
                }
            },
            Migration(4, 5) {
                it.execSQL("ALTER TABLE Record ADD COLUMN exercise_exerciseType INTEGER NOT NULL DEFAULT 0")
                it.execSQL("ALTER TABLE Record ADD COLUMN exercise_title TEXT")
                it.execSQL("ALTER TABLE Record ADD COLUMN exercise_notes TEXT")
                it.execSQL("ALTER TABLE Record ADD COLUMN exercise_segmentsJson TEXT")
                it.execSQL("ALTER TABLE Record ADD COLUMN exercise_lapsJson TEXT")
                it.execSQL("ALTER TABLE Record ADD COLUMN exercise_hasRoute INTEGER NOT NULL DEFAULT 0")
            },
            Migration(5, 6) {
                it.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS VaccinationEntry (
                        id TEXT NOT NULL PRIMARY KEY,
                        cvxCode TEXT,
                        displayName TEXT NOT NULL,
                        occurredAt INTEGER NOT NULL,
                        lotNumber TEXT,
                        site TEXT,
                        route TEXT,
                        doseQuantity TEXT,
                        performer TEXT,
                        note TEXT,
                        fhirResourceId TEXT,
                        dataSourceId TEXT
                    )
                    """.trimIndent()
                )
                it.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_VaccinationEntry_occurredAt " +
                        "ON VaccinationEntry (occurredAt)"
                )
                it.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS MedicationEntry (
                        id TEXT NOT NULL PRIMARY KEY,
                        rxcui TEXT,
                        displayName TEXT NOT NULL,
                        strength TEXT,
                        doseForm TEXT,
                        status TEXT NOT NULL,
                        startedAt INTEGER NOT NULL,
                        endedAt INTEGER,
                        dosageText TEXT,
                        note TEXT,
                        fhirResourceId TEXT,
                        dataSourceId TEXT
                    )
                    """.trimIndent()
                )
                it.execSQL("CREATE INDEX IF NOT EXISTS index_MedicationEntry_startedAt ON MedicationEntry (startedAt)")
                it.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS MedicalAttachment (
                        id TEXT NOT NULL PRIMARY KEY,
                        vaccinationId TEXT NOT NULL,
                        fileName TEXT NOT NULL,
                        displayName TEXT NOT NULL,
                        mimeType TEXT NOT NULL,
                        sizeBytes INTEGER NOT NULL,
                        importedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                it.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_MedicalAttachment_vaccinationId " +
                        "ON MedicalAttachment (vaccinationId)"
                )
            },
            Migration(6, 7) {
                it.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS MedicationSchedule (
                        id TEXT NOT NULL PRIMARY KEY,
                        medicationId TEXT NOT NULL,
                        enabled INTEGER NOT NULL DEFAULT 1,
                        times TEXT NOT NULL DEFAULT '',
                        repeatUnit TEXT NOT NULL DEFAULT 'Daily',
                        interval INTEGER NOT NULL DEFAULT 1,
                        daysOfWeek INTEGER NOT NULL DEFAULT 0,
                        anchorDate INTEGER NOT NULL,
                        endDate INTEGER
                    )
                    """.trimIndent()
                )
                it.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_MedicationSchedule_medicationId " +
                        "ON MedicationSchedule (medicationId)"
                )
            },
            Migration(7, 8) {
                it.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS AllergyEntry (
                        id TEXT NOT NULL PRIMARY KEY,
                        rxcui TEXT,
                        displayName TEXT NOT NULL,
                        category TEXT NOT NULL DEFAULT 'Medication',
                        criticality TEXT NOT NULL DEFAULT 'Unknown',
                        reaction TEXT,
                        onsetAt INTEGER,
                        recordedAt INTEGER NOT NULL,
                        note TEXT,
                        fhirResourceId TEXT,
                        dataSourceId TEXT
                    )
                    """.trimIndent()
                )
                it.execSQL("CREATE INDEX IF NOT EXISTS index_AllergyEntry_recordedAt ON AllergyEntry (recordedAt)")
                it.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS ConditionEntry (
                        id TEXT NOT NULL PRIMARY KEY,
                        icd10Code TEXT,
                        displayName TEXT NOT NULL,
                        status TEXT NOT NULL DEFAULT 'Active',
                        onsetAt INTEGER NOT NULL,
                        resolvedAt INTEGER,
                        note TEXT,
                        fhirResourceId TEXT,
                        dataSourceId TEXT
                    )
                    """.trimIndent()
                )
                it.execSQL("CREATE INDEX IF NOT EXISTS index_ConditionEntry_onsetAt ON ConditionEntry (onsetAt)")
            },
            Migration(8, 9) {
                it.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS LabResultEntry (
                        id TEXT NOT NULL PRIMARY KEY,
                        loincCode TEXT,
                        displayName TEXT NOT NULL,
                        value REAL,
                        valueText TEXT,
                        unit TEXT,
                        referenceLow REAL,
                        referenceHigh REAL,
                        takenAt INTEGER NOT NULL,
                        note TEXT,
                        fhirResourceId TEXT,
                        dataSourceId TEXT
                    )
                    """.trimIndent()
                )
                it.execSQL("CREATE INDEX IF NOT EXISTS index_LabResultEntry_takenAt ON LabResultEntry (takenAt)")
                it.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS HealthProfile (
                        id TEXT NOT NULL PRIMARY KEY,
                        pregnancyStatus TEXT NOT NULL DEFAULT 'Unknown',
                        dueDate INTEGER,
                        pregnancyRecordedAt INTEGER,
                        pregnancyFhirId TEXT,
                        smokingStatus TEXT NOT NULL DEFAULT 'Unknown',
                        smokingRecordedAt INTEGER,
                        smokingFhirId TEXT,
                        dataSourceId TEXT
                    )
                    """.trimIndent()
                )
            },
            Migration(9, 10) {
                it.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS ProfileAnswer (
                        loincCode TEXT NOT NULL PRIMARY KEY,
                        answerCode TEXT NOT NULL,
                        recordedAt INTEGER NOT NULL,
                        fhirResourceId TEXT,
                        dataSourceId TEXT
                    )
                    """.trimIndent()
                )
            },
            Migration(10, 11) {
                it.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS DoseEvent (
                        id TEXT NOT NULL PRIMARY KEY,
                        medicationId TEXT NOT NULL,
                        takenAt INTEGER NOT NULL,
                        fhirResourceId TEXT,
                        dataSourceId TEXT
                    )
                    """.trimIndent()
                )
                it.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_DoseEvent_medicationId_takenAt " +
                        "ON DoseEvent (medicationId, takenAt)"
                )
            },
            Migration(11, 12) {
                it.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS DeletedMedicalResource (
                        kind TEXT NOT NULL,
                        dataSourceId TEXT NOT NULL,
                        fhirResourceId TEXT NOT NULL,
                        fhirResourceType INTEGER NOT NULL,
                        retryDelete INTEGER NOT NULL,
                        PRIMARY KEY(kind, dataSourceId, fhirResourceId)
                    )
                    """.trimIndent()
                )
                it.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS PendingMirror (
                        kind TEXT NOT NULL,
                        rowId TEXT NOT NULL,
                        PRIMARY KEY(kind, rowId)
                    )
                    """.trimIndent()
                )
                // Anything that never reached Health Connect gets queued, so the first sync on the
                // new version pushes it rather than leaving it local forever.
                listOf(
                    "Vaccination" to "VaccinationEntry",
                    "Medication" to "MedicationEntry",
                    "Dose" to "DoseEvent",
                    "Allergy" to "AllergyEntry",
                    "Condition" to "ConditionEntry",
                    "LabResult" to "LabResultEntry",
                ).forEach { (kind, table) ->
                    it.execSQL(
                        "INSERT OR IGNORE INTO PendingMirror (kind, rowId) " +
                            "SELECT '$kind', id FROM $table WHERE fhirResourceId IS NULL"
                    )
                }
            },
            // v12 -> v13: dosage timing/planned end move onto MedicationEntry.
            Migration(12, 13) {
                it.execSQL("ALTER TABLE MedicationEntry ADD COLUMN plannedEndDate INTEGER")
                it.execSQL("ALTER TABLE MedicationEntry ADD COLUMN doseTimes TEXT NOT NULL DEFAULT ''")
                it.execSQL("ALTER TABLE MedicationEntry ADD COLUMN repeatUnit TEXT NOT NULL DEFAULT 'Daily'")
                it.execSQL("ALTER TABLE MedicationEntry ADD COLUMN doseInterval INTEGER NOT NULL DEFAULT 1")
                it.execSQL("ALTER TABLE MedicationEntry ADD COLUMN daysOfWeek INTEGER NOT NULL DEFAULT 0")
                it.execSQL("ALTER TABLE MedicationEntry ADD COLUMN scheduleAnchorDate INTEGER")
                it.execSQL("ALTER TABLE MedicationEntry ADD COLUMN remindersEnabled INTEGER NOT NULL DEFAULT 0")
                it.execSQL(
                    "UPDATE MedicationEntry SET " +
                        "doseTimes = (SELECT times FROM MedicationSchedule WHERE MedicationSchedule.medicationId = MedicationEntry.id), " +
                        "repeatUnit = (SELECT repeatUnit FROM MedicationSchedule WHERE MedicationSchedule.medicationId = MedicationEntry.id), " +
                        "doseInterval = (SELECT interval FROM MedicationSchedule WHERE MedicationSchedule.medicationId = MedicationEntry.id), " +
                        "daysOfWeek = (SELECT daysOfWeek FROM MedicationSchedule WHERE MedicationSchedule.medicationId = MedicationEntry.id), " +
                        "scheduleAnchorDate = (SELECT anchorDate FROM MedicationSchedule WHERE MedicationSchedule.medicationId = MedicationEntry.id), " +
                        "remindersEnabled = (SELECT enabled FROM MedicationSchedule WHERE MedicationSchedule.medicationId = MedicationEntry.id), " +
                        "plannedEndDate = (SELECT endDate FROM MedicationSchedule WHERE MedicationSchedule.medicationId = MedicationEntry.id) " +
                        "WHERE EXISTS (SELECT 1 FROM MedicationSchedule WHERE MedicationSchedule.medicationId = MedicationEntry.id)"
                )
                it.execSQL("DROP INDEX IF EXISTS index_MedicationSchedule_medicationId")
                it.execSQL("DROP TABLE IF EXISTS MedicationSchedule")
            },
            // v13 -> v14: lab PDF linkage + lab-test catalogue.
            Migration(13, 14) {
                it.execSQL("ALTER TABLE LabResultEntry ADD COLUMN sourceDocumentId TEXT")
                it.execSQL("ALTER TABLE LabResultEntry ADD COLUMN sourcePage INTEGER")
                it.execSQL("ALTER TABLE LabResultEntry ADD COLUMN panel TEXT")
                it.execSQL(
                    "CREATE TABLE IF NOT EXISTS LabDocument (id TEXT NOT NULL PRIMARY KEY, " +
                        "fileName TEXT NOT NULL, displayName TEXT NOT NULL, mimeType TEXT NOT NULL, " +
                        "sizeBytes INTEGER NOT NULL, pageCount INTEGER NOT NULL, importedAt INTEGER NOT NULL)"
                )
                it.execSQL("CREATE INDEX IF NOT EXISTS index_LabDocument_importedAt ON LabDocument (importedAt)")
                it.execSQL(
                    "CREATE TABLE IF NOT EXISTS LabTestCatalogEntry (id TEXT NOT NULL PRIMARY KEY, " +
                        "loincCode TEXT, displayName TEXT NOT NULL, unit TEXT, referenceLow REAL, " +
                        "referenceHigh REAL, panel TEXT)"
                )
                it.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_LabTestCatalogEntry_displayName " +
                        "ON LabTestCatalogEntry (displayName)"
                )
            }
        )
    }
}
