package com.vayunmathur.health.data

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Runs every Room migration against a real SQLite file.
 *
 * In-memory databases are created at the latest version, so without this
 * the migration chain - the code that protects every existing install's
 * data on upgrade - never executes in tests.
 */
@RunWith(RobolectricTestRunner::class)
class MigrationsTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()

    /** Minimal [SQLiteConnection] over a framework database. */
    private class FrameworkConnection(private val db: SQLiteDatabase) : SQLiteConnection {
        override fun prepare(sql: String): SQLiteStatement = FrameworkStatement(db, sql)
        override fun inTransaction(): Boolean = db.inTransaction()
        override fun close() = db.close()
    }

    private class FrameworkStatement(private val db: SQLiteDatabase, private val sql: String) : SQLiteStatement {
        override fun step(): Boolean {
            db.execSQL(sql)
            return false
        }
        override fun bindBlob(index: Int, value: ByteArray) = Unit
        override fun bindDouble(index: Int, value: Double) = Unit
        override fun bindLong(index: Int, value: Long) = Unit
        override fun bindText(index: Int, value: String) = Unit
        override fun bindNull(index: Int) = Unit
        override fun getBlob(index: Int): ByteArray = throw UnsupportedOperationException()
        override fun getDouble(index: Int): Double = throw UnsupportedOperationException()
        override fun getLong(index: Int): Long = throw UnsupportedOperationException()
        override fun getText(index: Int): String = throw UnsupportedOperationException()
        override fun isNull(index: Int): Boolean = throw UnsupportedOperationException()
        override fun getColumnCount(): Int = 0
        override fun getColumnName(index: Int): String = throw UnsupportedOperationException()
        override fun getColumnType(index: Int): Int = throw UnsupportedOperationException()
        override fun reset() = Unit
        override fun clearBindings() = Unit
        override fun close() = Unit
    }

    @Test
    fun `all migrations apply cleanly in order`() {
        val file = File(context.cacheDir, "migration-probe.db")
        file.delete()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        // Minimal v4-era Record table: migration 4->5 only adds columns to
        // it, later migrations create their own tables.
        raw.execSQL(
            "CREATE TABLE Record (id TEXT NOT NULL, `index` INTEGER NOT NULL, type TEXT NOT NULL, " +
                "startTime INTEGER NOT NULL, endTime INTEGER NOT NULL, value REAL NOT NULL, " +
                "secondaryValue REAL NOT NULL, metadata TEXT, primaryKey TEXT NOT NULL PRIMARY KEY)"
        )
        val connection = FrameworkConnection(raw)
        runBlocking {
            HealthDatabase.migrations
                .filter { it.startVersion >= 4 }
                .forEach { migration -> migration.migrate(connection) }
        }

        // Tables the chain must have created by v13.
        val tables = mutableSetOf<String>()
        raw.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { cursor ->
            while (cursor.moveToNext()) tables.add(cursor.getString(0))
        }
        assertTrue("VaccinationEntry" in tables, "vaccination table created: $tables")
        assertTrue("MedicationEntry" in tables, "medication table created")
        // Created at 6->7, then dropped at 12->13 once its timing had been
        // copied onto MedicationEntry.
        assertTrue("MedicationSchedule" !in tables, "schedule table dropped at v13: $tables")
        // 4->5 added the exercise columns to Record.
        val columns = mutableSetOf<String>()
        raw.rawQuery("PRAGMA table_info(Record)", null).use { cursor ->
            while (cursor.moveToNext()) columns.add(cursor.getString(1))
        }
        assertTrue("exercise_title" in columns, "exercise columns added: $columns")
        assertTrue("exercise_hasRoute" in columns)
        val medColumns = mutableSetOf<String>()
        raw.rawQuery("PRAGMA table_info(MedicationEntry)", null).use { cursor ->
            while (cursor.moveToNext()) medColumns.add(cursor.getString(1))
        }
        assertTrue("plannedEndDate" in medColumns, "planned end column added: $medColumns")
        assertTrue("doseTimes" in medColumns, "dose timing column added")
        assertTrue("remindersEnabled" in medColumns, "reminder toggle column added")
        raw.close()
        file.delete()
    }

    @Test
    fun `migration chain spans version 1 to 13 without gaps`() {
        val migrations = HealthDatabase.migrations
        val sorted = migrations.sortedBy { it.startVersion }
        assertTrue(sorted.first().startVersion == 1)
        assertTrue(sorted.last().endVersion == 13)
        for (i in 0 until sorted.size - 1) {
            assertTrue(sorted[i].endVersion == sorted[i + 1].startVersion, "gap after version ${sorted[i].endVersion}")
        }
    }

    @Test
    fun `v1 database upgrades to v13 shape and keeps its rows`() {
        val file = File(context.cacheDir, "migration-v1-probe.db")
        file.delete()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        // The v1 schema exactly as 74d509796 shipped it: Record only, no
        // embedded nutrition/sleep/exercise columns and no index.
        raw.execSQL(
            "CREATE TABLE Record (id TEXT NOT NULL, `index` INTEGER NOT NULL, type TEXT NOT NULL, " +
                "startTime INTEGER NOT NULL, endTime INTEGER NOT NULL, value REAL NOT NULL, " +
                "secondaryValue REAL NOT NULL, primaryKey TEXT NOT NULL PRIMARY KEY)"
        )
        raw.execSQL(
            "INSERT INTO Record (id, `index`, type, startTime, endTime, value, secondaryValue, primaryKey) " +
                "VALUES ('steps-1', 0, 'Steps', 1000, 2000, 42.0, 0.0, 'steps-1-0')"
        )
        val connection = FrameworkConnection(raw)
        runBlocking {
            HealthDatabase.migrations
                .sortedBy { it.startVersion }
                .forEach { migration -> migration.migrate(connection) }
        }

        val tables = mutableSetOf<String>()
        raw.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { cursor ->
            while (cursor.moveToNext()) tables.add(cursor.getString(0))
        }
        // Food-logging tables from 2->3, medical tables from 5->...->11->12.
        assertTrue("Ingredient" in tables, "ingredient table created: $tables")
        assertTrue("RecipeIngredient" in tables, "recipe ingredient table created")
        assertTrue("VaccinationEntry" in tables, "vaccination table created")
        assertTrue("PendingMirror" in tables, "pending mirror table created")

        val columns = mutableSetOf<String>()
        raw.rawQuery("PRAGMA table_info(Record)", null).use { cursor ->
            while (cursor.moveToNext()) columns.add(cursor.getString(1))
        }
        assertTrue("nutrition_protein" in columns, "nutrition columns added: $columns")
        assertTrue("nutrition_calories" in columns, "calories column added by 2->3")
        assertTrue("metadata" in columns, "metadata column added by 2->3")
        assertTrue("sleep_stagesJson" in columns, "sleep columns added by 3->4")
        assertTrue("exercise_title" in columns, "exercise columns added by 4->5")

        val indices = mutableSetOf<String>()
        raw.rawQuery("SELECT name FROM sqlite_master WHERE type='index'", null).use { cursor ->
            while (cursor.moveToNext()) indices.add(cursor.getString(0))
        }
        assertTrue("index_Record_type_startTime_endTime" in indices, "record index created: $indices")

        // The pre-migration row survives the 1->2 table rebuild.
        raw.rawQuery("SELECT value FROM Record WHERE primaryKey = 'steps-1-0'", null).use { cursor ->
            assertTrue(cursor.moveToFirst(), "v1 row preserved")
            assertTrue(cursor.getDouble(0) == 42.0, "v1 row value preserved")
        }
        raw.close()
        file.delete()
    }


    @Test
    fun `v12 to v13 copies schedule timing and end date onto the medication`() {
        val file = File(context.cacheDir, "migration-v12-probe.db")
        file.delete()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        // The v12 shapes of the two tables, as the v12 schema file records them.
        raw.execSQL(
            "CREATE TABLE MedicationEntry (id TEXT NOT NULL PRIMARY KEY, rxcui TEXT, " +
                "displayName TEXT NOT NULL, strength TEXT, doseForm TEXT, status TEXT NOT NULL, " +
                "startedAt INTEGER NOT NULL, endedAt INTEGER, dosageText TEXT, note TEXT, " +
                "fhirResourceId TEXT, dataSourceId TEXT)"
        )
        raw.execSQL(
            "CREATE TABLE MedicationSchedule (id TEXT NOT NULL PRIMARY KEY, medicationId TEXT NOT NULL, " +
                "enabled INTEGER NOT NULL, times TEXT NOT NULL, repeatUnit TEXT NOT NULL, " +
                "`interval` INTEGER NOT NULL, daysOfWeek INTEGER NOT NULL, anchorDate INTEGER NOT NULL, " +
                "endDate INTEGER)"
        )
        // LocalDate epoch days: 2026-03-02 = anchor, 2026-06-01 = planned end.
        val anchorDays = kotlinx.datetime.LocalDate(2026, 3, 2).toEpochDays()
        val endDays = kotlinx.datetime.LocalDate(2026, 6, 1).toEpochDays()
        raw.execSQL(
            "INSERT INTO MedicationEntry (id, displayName, status, startedAt) " +
                "VALUES ('med-1', 'Copied Med', 'Active', 1000)"
        )
        raw.execSQL(
            "INSERT INTO MedicationSchedule (id, medicationId, enabled, times, repeatUnit, `interval`, daysOfWeek, anchorDate, endDate) " +
                "VALUES ('sched-1', 'med-1', 1, '28800,72000', 'Weekly', 2, 18, $anchorDays, $endDays)"
        )
        raw.execSQL(
            "INSERT INTO MedicationEntry (id, displayName, status, startedAt) " +
                "VALUES ('med-2', 'Plain Med', 'Active', 1000)"
        )
        val connection = FrameworkConnection(raw)
        runBlocking {
            HealthDatabase.migrations
                .single { it.startVersion == 12 }
                .migrate(connection)
        }

        raw.rawQuery(
            "SELECT doseTimes, repeatUnit, doseInterval, daysOfWeek, scheduleAnchorDate, remindersEnabled, plannedEndDate " +
                "FROM MedicationEntry WHERE id = 'med-1'", null
        ).use { cursor ->
            assertTrue(cursor.moveToFirst(), "migrated medication present")
            assertTrue(cursor.getString(0) == "28800,72000", "dose times copied: ${cursor.getString(0)}")
            assertTrue(cursor.getString(1) == "Weekly", "repeat unit copied")
            assertTrue(cursor.getLong(2) == 2L, "interval copied")
            assertTrue(cursor.getLong(3) == 18L, "weekdays copied")
            assertTrue(cursor.getLong(4) == anchorDays, "anchor copied")
            assertTrue(cursor.getLong(5) == 1L, "reminder toggle copied from enabled")
            assertTrue(cursor.getLong(6) == endDays, "planned end copied from schedule endDate")
        }
        raw.rawQuery(
            "SELECT doseTimes, remindersEnabled, plannedEndDate FROM MedicationEntry WHERE id = 'med-2'", null
        ).use { cursor ->
            assertTrue(cursor.moveToFirst(), "unscheduled medication present")
            assertTrue(cursor.getString(0) == "", "no timing defaults to empty")
            assertTrue(cursor.getLong(1) == 0L, "reminders default off")
            assertTrue(cursor.isNull(2), "no planned end by default")
        }
        val tables = mutableSetOf<String>()
        raw.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { cursor ->
            while (cursor.moveToNext()) tables.add(cursor.getString(0))
        }
        assertTrue("MedicationSchedule" !in tables, "schedule table dropped: $tables")
        raw.close()
        file.delete()
    }
}
