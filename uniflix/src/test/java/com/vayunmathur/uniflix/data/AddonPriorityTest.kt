package com.vayunmathur.uniflix.data

import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * M2: new addons take max(priority)+1 (count() collides after a non-last
 * deletion), and priority swaps re-read current values inside the DAO
 * transaction instead of trusting the caller's stale snapshots.
 */
@RunWith(RobolectricTestRunner::class)
class AddonPriorityTest {

    private fun db(): UniflixDatabase {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        return Room.inMemoryDatabaseBuilder(ctx, UniflixDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    private suspend fun AddonDao.insert(name: String, priority: Int): Long = upsert(
        AddonEntity(
            manifestUrl = "https://$name.example/manifest.json",
            baseUrl = "https://$name.example", addonId = name, name = name,
            priority = priority,
        ),
    )

    @Test fun nextPriorityIsMaxPlusOneAfterMiddleDeletion() = runTest {
        val dao = db().addonDao()
        dao.insert("a", 0)
        val middle = dao.insert("b", 1)
        dao.insert("c", 2)
        dao.deleteById(middle)
        // count() is 2, which would collide with c's priority.
        assertEquals(3, (dao.maxPriority() ?: -1) + 1)
        val newId = dao.insert("d", (dao.maxPriority() ?: -1) + 1)
        assertEquals(3, dao.getById(newId)?.priority)
        val priorities = dao.observeAllOrdered().first().map { it.priority }
        assertEquals(priorities.distinct(), priorities)
    }

    @Test fun swapReReadsCurrentPrioritiesNotStaleSnapshots() = runTest {
        val dao = db().addonDao()
        val a = dao.insert("a", 0)
        val b = dao.insert("b", 1)
        // Priority changed after any caller snapshot was taken.
        dao.setPriority(a, 10)
        dao.swapPriorities(a, b)
        assertEquals(1, dao.getById(a)?.priority)
        assertEquals(10, dao.getById(b)?.priority)
    }

    @Test fun tiedPrioritiesUntieThenSwapReorders() = runTest {
        val dao = db().addonDao()
        val a = dao.insert("a", 2)
        val b = dao.insert("b", 2)
        dao.swapPriorities(a, b)
        assertEquals(2, dao.getById(a)?.priority)
        assertEquals(3, dao.getById(b)?.priority)
        // Now distinct, a further swap actually exchanges them.
        dao.swapPriorities(a, b)
        assertEquals(3, dao.getById(a)?.priority)
        assertEquals(2, dao.getById(b)?.priority)
    }

    @Test fun swapWithDeletedRowIsNoOp() = runTest {
        val dao = db().addonDao()
        val a = dao.insert("a", 0)
        val b = dao.insert("b", 1)
        dao.deleteById(b)
        dao.swapPriorities(a, b)
        assertEquals(0, dao.getById(a)?.priority)
    }
}
