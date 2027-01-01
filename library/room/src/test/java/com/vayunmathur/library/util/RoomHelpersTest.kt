package com.vayunmathur.library.util

import android.content.Context
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** Unit tests for Room helpers (`DefaultConverters`, `MatchingDao`, database cache). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomHelpersTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun defaultConvertersRoundTrip() {
        val c = DefaultConverters()
        val instant = Instant.fromEpochSeconds(1_700_000_000)
        assertEquals(instant, c.toInstant(c.fromInstant(instant)))
        assertNull(c.fromInstantNullable(null))
        assertNull(c.toInstantNullable(null))
        assertEquals(instant, c.toInstantNullable(c.fromInstantNullable(instant)))
        assertEquals(listOf(1L, 2L), c.toList(c.fromList(listOf(1L, 2L))))
        assertNull(c.fromList(null))
        assertNull(c.toList(null))
        assertEquals(listOf("a", "b"), c.toListS(c.fromListS(listOf("a", "b"))))
        assertEquals(1500L, c.fromDuration(1500.milliseconds))
        assertEquals(1500.milliseconds, c.toDuration(1500L))
        assertNull(c.fromDurationNullable(null))
        assertNull(c.toDurationNullable(null))
        assertEquals(LocalTime(13, 30, 15), c.toLocalTime(c.fromLocalTime(LocalTime(13, 30, 15))))
    }

    @Test
    fun matchingDaoCrudAndDirections() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ctx, RoomHelpersTestDb::class.java).allowMainThreadQueries().build()
        try {
            val dao = db.matchingDao()
            val id = dao.upsert(ManyManyMatching(leftID = 1, rightID = 10, type = 7))
            assertTrue(id > 0)
            dao.upsert(listOf(ManyManyMatching(1, 11, 7), ManyManyMatching(2, 10, 7), ManyManyMatching(1, 10, 8)))
            assertEquals(listOf(10L, 11L), dao.getFromLeft(1, 7).sorted())
            assertEquals(listOf(1L, 2L), dao.getFromRight(10, 7).sorted())
            assertEquals(3, dao.flow().first().count { it.type == 7 })
            dao.deleteMatch(1, 10, 7)
            assertEquals(listOf(11L), dao.getFromLeft(1, 7))
            dao.deleteFromRight(10, 7)
            assertEquals(emptyList(), dao.getFromRight(10, 7))
            dao.deleteFromLeft(1, 7)
            assertEquals(emptyList(), dao.getFromLeft(1, 7))
            // Remaining row is type 8; deleteByType then clear.
            dao.deleteByType(8)
            assertTrue(dao.flow().first().isEmpty())
            val row = ManyManyMatching(5, 6, 1)
            dao.upsert(row)
            val stored = dao.flow().first().single()
            assertEquals(1, dao.delete(stored))
            closeCachedDatabase<RoomHelpersTestDb>() // no cached db: must be a safe no-op
            databases[RoomHelpersTestDb::class] = db
            closeCachedDatabase<RoomHelpersTestDb>()
            assertFalse(databases.containsKey(RoomHelpersTestDb::class))
        } finally {
            runCatching { db.close() }
        }
    }
}

@Database(entities = [ManyManyMatching::class], version = 1, exportSchema = false)
abstract class RoomHelpersTestDb : RoomDatabase() {
    abstract fun matchingDao(): MatchingDao
}
