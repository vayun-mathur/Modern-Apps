package com.vayunmathur.communicate.data

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.rcs.RcsCachedMessage
import com.vayunmathur.communicate.data.rcs.RcsDatabase
import com.vayunmathur.communicate.data.signal.SignalCachedMessage
import com.vayunmathur.communicate.data.signal.SignalDatabase
import com.vayunmathur.communicate.data.whatsapp.WhatsAppCachedMessage
import com.vayunmathur.communicate.data.whatsapp.WhatsAppDatabase
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression: getLatestPerConversation must return exactly one row per
 * conversation — its newest message. The old query
 * `timestamp IN (SELECT MAX(timestamp) ... GROUP BY conversation)` leaked any
 * older message whose timestamp happened to equal another conversation's
 * maximum, producing duplicate threads with stale snippets.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LatestPerConversationTest {

    private val dbs = mutableListOf<androidx.room3.RoomDatabase>()

    @AfterTest
    fun tearDown() {
        dbs.forEach { it.close() }
        dbs.clear()
    }

    private inline fun <reified T : androidx.room3.RoomDatabase> inMemory(): T {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        return Room.inMemoryDatabaseBuilder(ctx, T::class.java)
            .setDriver(BundledSQLiteDriver())
            .allowMainThreadQueries()
            .build()
            .also { dbs.add(it) }
    }

    @Test
    fun whatsAppLatestPerConversation_noCrossConversationLeak() = runTest {
        val dao = inMemory<WhatsAppDatabase>().cachedMessageDao()
        dao.upsert(WhatsAppCachedMessage("a1", "a@s.whatsapp.net", "a latest", 100L, false))
        dao.upsert(WhatsAppCachedMessage("b-old", "b@s.whatsapp.net", "b old", 100L, false))
        dao.upsert(WhatsAppCachedMessage("b-new", "b@s.whatsapp.net", "b latest", 200L, false))

        val latest = dao.getLatestPerConversation()
        assertEquals(listOf("b-new", "a1"), latest.map { it.messageId })
    }

    @Test
    fun signalLatestPerConversation_noCrossConversationLeak() = runTest {
        val dao = inMemory<SignalDatabase>().cachedMessageDao()
        dao.upsert(SignalCachedMessage("a1", "conv-a", "a latest", 100L, false))
        dao.upsert(SignalCachedMessage("b-old", "conv-b", "b old", 100L, false))
        dao.upsert(SignalCachedMessage("b-new", "conv-b", "b latest", 200L, false))

        val latest = dao.getLatestPerConversation()
        assertEquals(listOf("b-new", "a1"), latest.map { it.messageId })
    }

    @Test
    fun rcsLatestPerConversation_noCrossConversationLeak() = runTest {
        val dao = inMemory<RcsDatabase>().cachedMessageDao()
        dao.upsert(RcsCachedMessage("a1", "conv-a", "a latest", 100L, false))
        dao.upsert(RcsCachedMessage("b-old", "conv-b", "b old", 100L, false))
        dao.upsert(RcsCachedMessage("b-new", "conv-b", "b latest", 200L, false))

        val latest = dao.getLatestPerConversation()
        assertEquals(listOf("b-new", "a1"), latest.map { it.messageId })
    }

    @Test
    fun whatsAppLatestPerConversation_sameTimestampTieReturnsOneRow() = runTest {
        val dao = inMemory<WhatsAppDatabase>().cachedMessageDao()
        dao.upsert(WhatsAppCachedMessage("m1", "a@s.whatsapp.net", "first", 200L, false))
        dao.upsert(WhatsAppCachedMessage("m2", "a@s.whatsapp.net", "second", 200L, false))

        val latest = dao.getLatestPerConversation()
        assertEquals(1, latest.size)
        assertEquals("m2", latest.first().messageId)
    }
}
