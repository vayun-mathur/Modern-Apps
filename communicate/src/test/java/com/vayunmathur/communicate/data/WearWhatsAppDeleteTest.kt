package com.vayunmathur.communicate.data

import android.app.Application
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.communicate.data.whatsapp.WhatsAppCachedMessage
import com.vayunmathur.communicate.data.whatsapp.WhatsAppClient
import com.vayunmathur.communicate.data.whatsapp.WhatsAppConversation
import com.vayunmathur.communicate.data.whatsapp.WhatsAppDatabase
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression test for WhatsApp DeleteThread when WhatsAppSyncService is stopped
 * (`WhatsAppClient.db == null`, socket disconnected): local conversation AND
 * cached messages must be removed synchronously via [WhatsAppDatabase] before
 * returning `true`, so a subsequent snapshot publish cannot resurrect the thread.
 */
@RunWith(AndroidJUnit4::class)
class WearWhatsAppDeleteTest {

    private lateinit var db: WhatsAppDatabase
    private val jid = "15551234567@s.whatsapp.net"

    @BeforeTest
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(app, WhatsAppDatabase::class.java)
            .setSingleConnectionPool()
            .allowMainThreadQueries()
            .build()
        WhatsAppDatabase.overrideForTest = db
        // Simulate stopped WhatsAppSyncService: client db & socket are null/Idle.
        WhatsAppClient.db = null
        WhatsAppClient.webSocket = null
        WhatsAppClient.stateMutable.value = WhatsAppClient.State.Idle
    }

    @AfterTest
    fun tearDown() {
        WhatsAppDatabase.overrideForTest = null
        db.close()
    }

    @Test
    fun deleteWhatsAppThreadSucceedsWhenSyncServiceStoppedAndRemovesCachedMessages() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        db.conversationDao().upsert(WhatsAppConversation(chatJid = jid, lastMessageTimestamp = 1_000L))
        db.cachedMessageDao().upsert(
            WhatsAppCachedMessage(
                messageId = "msg-1",
                conversationJid = jid,
                body = "hello",
                timestamp = 1_000L,
                outgoing = false,
            ),
        )

        val thread = SmsThread(
            threadId = 10L,
            address = "+15551234567",
            displayName = "Alice",
            snippet = "hello",
            timestampMillis = 1_000L,
            unreadCount = 1,
            line = CommunicateLine.WhatsApp,
            remoteId = jid,
        )
        assertTrue(CommunicateRepository.deleteConversation(app, thread))
        assertNull(db.conversationDao().getConversation(jid))
        assertTrue(db.cachedMessageDao().getForConversation(jid).isEmpty())
    }
}
