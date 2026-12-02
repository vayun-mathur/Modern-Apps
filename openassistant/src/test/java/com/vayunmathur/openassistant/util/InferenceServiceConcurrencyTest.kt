package com.vayunmathur.openassistant.util

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.vayunmathur.openassistant.platform.ChatResult
import kotlinx.coroutines.delay
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Two conversations generating at once: both complete, their chunks
 * interleave, and neither waits for the other to finish first (the old
 * single-threaded job loop serialised whole turns).
 */
@RunWith(RobolectricTestRunner::class)
class InferenceServiceConcurrencyTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val messageDao = InferenceServiceFakeEngineTest.FakeMessageDao()
    private val conversationDao = InferenceServiceFakeEngineTest.FakeConversationDao()
    private val chunkOrder = Collections.synchronizedList(mutableListOf<String>())
    private var controller: org.robolectric.android.controller.ServiceController<InferenceService>? = null

    @AfterTest fun tearDown() {
        InferenceService.halt = false
        InferenceService.newTitle = null
        try { controller?.destroy() } catch (_: Exception) {}
    }

    @Test fun twoConversationsGenerateConcurrentlyAndBothComplete() {
        val engine = InferenceServiceFakeEngineTest.FakeEngine(
            chatBehavior = { request, onText ->
                val tag = if (request.userText.contains("one")) "one" else "two"
                for (i in 1..4) {
                    chunkOrder += "$tag$i"
                    onText("$tag chunk $i")
                    delay(40)
                }
                ChatResult.Reply("$tag final", halted = false)
            },
        )
        val c = Robolectric.buildService(InferenceService::class.java)
        controller = c
        val service = c.get()
        service.messageDaoOverride = messageDao
        service.conversationDaoOverride = conversationDao
        service.memoryDaoOverride = InferenceServiceFakeEngineTest.FakeMemoryDao()
        service.engineFactory = { engine }
        c.create()
        service.onStartCommand(Intent(ctx, InferenceService::class.java).apply {
            putExtra("conversation_id", 1L); putExtra("user_text", "question one")
        }, 0, 1)
        service.onStartCommand(Intent(ctx, InferenceService::class.java).apply {
            putExtra("conversation_id", 2L); putExtra("user_text", "question two")
        }, 0, 2)
        val deadline = System.currentTimeMillis() + 20_000
        fun done(): Boolean =
            messageDao.assistantTexts(1L).any { it.contains("one final") } &&
                messageDao.assistantTexts(2L).any { it.contains("two final") }
        while (System.currentTimeMillis() < deadline && !done()) Thread.sleep(25)
        assertTrue(done(), "both conversations should complete: conv1=${messageDao.assistantTexts(1L)} conv2=${messageDao.assistantTexts(2L)}")
        val seq = synchronized(chunkOrder) { chunkOrder.toList() }
        assertTrue(seq.indexOf("two1") in 0 until seq.indexOf("one4"), "chunks should interleave, got $seq")
    }
}
