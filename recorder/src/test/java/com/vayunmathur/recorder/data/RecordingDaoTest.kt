package com.vayunmathur.recorder.data

import android.content.Context
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** DAO logic on an in-memory Room database (JVM, Robolectric). */
@RunWith(RobolectricTestRunner::class)
class RecordingDaoTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val db: RecorderDatabase =
        Room
            .inMemoryDatabaseBuilder(context, RecorderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    private val dao get() = db.recordingDao()

    @AfterTest fun close() = db.close()

    private fun recording(
        title: String,
        createdAt: Long,
    ) = Recording(
        title = title,
        createdAt = createdAt,
        durationMs = 1_000L,
        fileName = "recording-$createdAt.m4a",
        sizeBytes = 128L,
    )

    @Test
    fun newestFirstOrderingAndCrud() =
        runTest {
            val older = dao.upsert(recording("Older", createdAt = 1_000L))
            val newer = dao.upsert(recording("Newer", createdAt = 2_000L))
            assertTrue(older > 0 && newer > 0)
            assertEquals(listOf("Newer", "Older"), dao.getAll().map { it.title })
            assertEquals(listOf("Newer", "Older"), dao.getAllFlow().first().map { it.title })
            assertEquals("Older", dao.getById(older)?.title)
            assertEquals("Newer", dao.getByIdFlow(newer).first()?.title)
            assertNull(dao.getById(9999L))
        }

    @Test
    fun renameViaUpsertAndDeleteById() =
        runTest {
            val id = dao.upsert(recording("Before", createdAt = 3_000L))
            val row = assertNotNull(dao.getById(id))
            dao.upsert(row.copy(title = "After"))
            assertEquals("After", dao.getById(id)?.title)
            assertEquals(1, dao.countByFileName(row.fileName))
            dao.deleteById(id)
            assertNull(dao.getById(id))
            assertEquals(0, dao.countByFileName(row.fileName))
            assertTrue(dao.getAll().isEmpty())
        }

    @Test
    fun sameTimestampFallsBackToIdOrder() =
        runTest {
            dao.upsert(recording("First", createdAt = 5_000L))
            dao.upsert(recording("Second", createdAt = 5_000L))
            assertEquals(listOf("Second", "First"), dao.getAll().map { it.title })
        }
}
