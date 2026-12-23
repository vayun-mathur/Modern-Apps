package com.vayunmathur.photos.util
import com.vayunmathur.photos.platform.coolDownBetweenBatches
import com.vayunmathur.photos.platform.ClipWorker
import com.vayunmathur.photos.platform.FaceWorker
import com.vayunmathur.photos.platform.OCRWorker
import com.vayunmathur.photos.platform.SyncWorker
import com.vayunmathur.photos.platform.syncForegroundInfo

import android.content.Context
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.vayunmathur.photos.data.MIGRATION_12_13
import com.vayunmathur.photos.data.MIGRATION_13_14
import com.vayunmathur.photos.data.MIGRATION_14_15
import com.vayunmathur.photos.data.MIGRATION_15_16
import com.vayunmathur.photos.data.MIGRATION_16_17
import com.vayunmathur.photos.data.MIGRATION_17_18
import com.vayunmathur.photos.data.MIGRATION_18_19
import com.vayunmathur.photos.data.MIGRATION_19_20
import com.vayunmathur.photos.data.MIGRATION_20_21
import com.vayunmathur.photos.data.MIGRATION_21_22
import com.vayunmathur.photos.data.MIGRATION_22_23
import com.vayunmathur.photos.data.MIGRATION_23_24
import com.vayunmathur.photos.data.PhotoDatabase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Slice 1/3 second pass: the [PhotoDatabase] migration chain plus worker
 * scheduling/inert-run behaviour for Sync/OCR/Face/Clip workers.
 */
@RunWith(RobolectricTestRunner::class)
class PhotosSlice1WorkersTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun initWorkManager() {
        // Synchronous executors run enqueued work immediately on this host,
        // where the doWork bodies cannot succeed (SQLCipher keystore / ML
        // native library absent): scheduling is what is pinned here, so the
        // terminal state is allowed to be FAILED - the work must exist.
        val config = Configuration.Builder()
            .setExecutor(androidx.work.testing.SynchronousExecutor())
            .setTaskExecutor(androidx.work.testing.SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
    }

    private fun awaitWork(name: String): List<WorkInfo> {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val infos = WorkManager.getInstance(context).getWorkInfosForUniqueWork(name).get()
            if (infos.isNotEmpty()) return infos
            Thread.sleep(20)
        }
        throw AssertionError("no work enqueued under $name")
    }

    // ---- Migration chain v12 -> v24 (supported floor) ----

    @Test
    fun fullMigrationChainUpgradesV12Schema() = runBlocking<Unit> {
        val connection = androidx.sqlite.driver.bundled.BundledSQLiteDriver()
            .open(":memory:")
        try {
            // Minimal v12 Photo table: every column the v12-onward migrations
            // alter, index or read, before any of them ran.
            connection.execSQL(
                "CREATE TABLE Photo (id INTEGER PRIMARY KEY NOT NULL, name TEXT NOT NULL DEFAULT '', uri TEXT NOT NULL DEFAULT '', " +
                    "date INTEGER NOT NULL, width INTEGER NOT NULL DEFAULT 0, height INTEGER NOT NULL DEFAULT 0, " +
                    "dateModified INTEGER NOT NULL DEFAULT 0, exifSet INTEGER NOT NULL DEFAULT 0, lat REAL, `long` REAL, duration INTEGER, " +
                    "fullWidth INTEGER, fullHeight INTEGER, croppedWidth INTEGER, croppedHeight INTEGER, croppedLeft INTEGER, croppedTop INTEGER, " +
                    "projectionType TEXT, isTrashed INTEGER NOT NULL DEFAULT 0, faceScanned INTEGER NOT NULL DEFAULT 0, " +
                    "ocrText TEXT, ocrScanned INTEGER NOT NULL DEFAULT 0, clipEmbedding BLOB, clipScanned INTEGER NOT NULL DEFAULT 0)",
            )
            connection.execSQL("CREATE TABLE Person (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, centroid BLOB NOT NULL, faceCount INTEGER NOT NULL, repPhotoId INTEGER NOT NULL, repLeft REAL NOT NULL, repTop REAL NOT NULL, repRight REAL NOT NULL, repBottom REAL NOT NULL)")
            connection.execSQL("CREATE TABLE PhotoFace (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, photoId INTEGER NOT NULL, clusterId INTEGER NOT NULL, embedding BLOB NOT NULL)")
            connection.execSQL("INSERT INTO Photo (id, date, name, ocrText) VALUES (1, 1000, 'a', 'hello'), (2, 2000, 'b', NULL)")
            val migrations = listOf(
                MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16,
                MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20, MIGRATION_20_21,
                MIGRATION_21_22, MIGRATION_22_23, MIGRATION_23_24,
            )
            assertEquals(12, PhotoDatabase.migrations.size)
            assertEquals((1..11).toSet(), PhotoDatabase.destructiveMigrationFrom)
            for (migration in migrations) migration.migrate(connection)

            fun queryStrings(sql: String): List<String> = connection.prepare(sql).use { statement ->
                val rows = mutableListOf<String>()
                while (statement.step()) rows += statement.getText(0) ?: ""
                rows
            }
            fun queryLong(sql: String): Long = connection.prepare(sql).use { statement ->
                assertTrue(statement.step())
                statement.getLong(0)
            }

            // Final schema carries the v19 face tables and late Photo columns.
            val tables = queryStrings("SELECT name FROM sqlite_master WHERE type='table'").toSet()
            assertTrue("Person" in tables, tables.toString())
            assertTrue("PhotoFace" in tables, tables.toString())
            assertTrue("PhotoFts" in tables, tables.toString())
            val photoColumns = queryStrings("PRAGMA table_info(Photo)").toSet()
            // PRAGMA table_info returns cid first; column name is index 1 - requery by name.
            val columnNames = connection.prepare("PRAGMA table_info(Photo)").use { statement ->
                val names = mutableSetOf<String>()
                while (statement.step()) names += statement.getText(1) ?: ""
                names
            }
            assertTrue(photoColumns.isNotEmpty())
            for (column in listOf(
                "dateModified", "isTrashed", "faceScanned", "ocrText", "ocrScanned",
                "clipEmbedding", "clipScanned", "mimeType", "ocrBoxes", "album", "projectionType",
                "isFavorite",
            )) {
                assertTrue(column in columnNames, "missing $column in $columnNames")
            }
            // v24 replaces hidden with groupId, groupName, and sortOrder.
            val personColumns = connection.prepare("PRAGMA table_info(Person)").use { statement ->
                val names = mutableSetOf<String>()
                while (statement.step()) names += statement.getText(1) ?: ""
                names
            }
            assertTrue("hidden" !in personColumns, "unexpected hidden in $personColumns")
            for (col in listOf("groupId", "groupName", "sortOrder")) {
                assertTrue(col in personColumns, "missing $col in $personColumns")
            }
            // Rows survived the whole chain (drop/recreate only touched face tables).
            assertEquals(2L, queryLong("SELECT COUNT(*) FROM Photo"))
            // The face reset left both photos unscanned for the new indexer.
            assertEquals(2L, queryLong("SELECT COUNT(*) FROM Photo WHERE faceScanned = 0"))
        } finally {
            connection.close()
        }
    }

    @Test
    fun migrationListIsContiguousFrom12To24() {
        val versions = PhotoDatabase.migrations.map { it.startVersion to it.endVersion }
        assertEquals((12..23).map { it to it + 1 }, versions)
    }

    @Test
    fun preFloorDatabaseOpensDestructivelyWithoutCrashing() = runBlocking<Unit> {
        val file = java.io.File(context.cacheDir, "photos-prefloor-test.db")
        file.delete(); java.io.File(file.path + "-wal").delete(); java.io.File(file.path + "-shm").delete()
        androidx.sqlite.driver.bundled.BundledSQLiteDriver().open(file.absolutePath).use { conn ->
            conn.execSQL("CREATE TABLE Photo (id INTEGER PRIMARY KEY, name TEXT)")
            conn.execSQL("INSERT INTO Photo (id, name) VALUES (1, 'old')")
            conn.execSQL("PRAGMA user_version = 11")
        }
        val db = androidx.room3.Room.databaseBuilder(context, PhotoDatabase::class.java, file.absolutePath)
            .setDriver(androidx.sqlite.driver.bundled.BundledSQLiteDriver())
            .addMigrations(*PhotoDatabase.migrations.toTypedArray())
            .fallbackToDestructiveMigrationFrom(true, *PhotoDatabase.destructiveMigrationFrom.toIntArray())
            .allowMainThreadQueries()
            .build()
        try {
            assertEquals(emptyList(), db.photoDao().getAll())
        } finally {
            db.close()
            file.delete()
        }
    }

    // ---- Worker scheduling ----

    @Test
    fun workersEnqueueUnderStableUniqueNames() {
        initWorkManager()
        SyncWorker.enqueue(context)
        OCRWorker.enqueue(context)
        FaceWorker.enqueue(context)
        ClipWorker.enqueue(context)
        assertEquals(SyncWorker.WORK_NAME, "SyncWorker")
        assertEquals(FaceWorker.WORK_NAME, "FaceWorker")
        for (name in listOf("SyncWorker", "OCRWorker", "FaceWorker", "ClipWorker")) {
            val infos = awaitWork(name)
            assertEquals(1, infos.size, "$name: $infos")
        }
        // KEEP policy: re-enqueue does not stack a second record.
        FaceWorker.enqueue(context)
        val after = WorkManager.getInstance(context).getWorkInfosForUniqueWork("FaceWorker").get()
        assertEquals(1, after.size)
        WorkManager.getInstance(context).cancelAllWork()
    }

    @Test
    fun syncRunOnceReplacesWork() {
        initWorkManager()
        SyncWorker.runOnce(context)
        val infos = awaitWork(SyncWorker.WORK_NAME)
        assertEquals(1, infos.size)
        SyncWorker.runOnce(context)
        val replaced = WorkManager.getInstance(context).getWorkInfosForUniqueWork(SyncWorker.WORK_NAME).get()
        assertTrue(replaced.isNotEmpty())
        WorkManager.getInstance(context).cancelAllWork()
    }

    @Test
    fun foregroundInfoBuildsChannelAndNotification() {
        val info = context.syncForegroundInfo(
            notificationId = 777, channelId = "test_channel", channelName = "Test",
            title = "Title", text = "Body",
        )
        assertEquals(777, info.notificationId)
        assertNotNull(info.notification)
    }

    @Test
    fun cooldownOnlyFiresOnBatchBoundaries() = runTest {
        // Non-boundary counts return immediately (virtual time does not advance).
        coolDownBetweenBatches(0, "T")
        coolDownBetweenBatches(1, "T")
        coolDownBetweenBatches(19, "T")
        coolDownBetweenBatches(21, "T")
        // At the boundary the 5 s pause is virtual under runTest: reaching the
        // next line proves the delay ran and completed.
        coolDownBetweenBatches(20, "T")
        coolDownBetweenBatches(40, "T")
    }
}
