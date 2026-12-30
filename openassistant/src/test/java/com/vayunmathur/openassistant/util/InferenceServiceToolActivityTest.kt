package com.vayunmathur.openassistant.util

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.openassistant.data.Message
import com.vayunmathur.openassistant.domain.TOOL_ACTIVITY_ROLE
import com.vayunmathur.openassistant.platform.ChatResult
import com.vayunmathur.openassistant.util.InferenceServiceFakeEngineTest.FakeConversationDao
import com.vayunmathur.openassistant.util.InferenceServiceFakeEngineTest.FakeEngine
import com.vayunmathur.openassistant.util.InferenceServiceFakeEngineTest.FakeMemoryDao
import com.vayunmathur.openassistant.util.InferenceServiceFakeEngineTest.FakeMessageDao
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ServiceController
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class InferenceServiceToolActivityTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val messageDao = FakeMessageDao()
    private var controller: ServiceController<InferenceService>? = null

    @AfterTest
    fun tearDown() {
        InferenceService.halt = false
        runCatching { controller?.destroy() }
    }

    private fun startService(vararg fakes: FakeEngine): InferenceService {
        val queue = fakes.toMutableList()
        val c = Robolectric.buildService(InferenceService::class.java)
        controller = c
        val service = c.get()
        service.messageDaoOverride = messageDao
        service.conversationDaoOverride = FakeConversationDao()
        service.memoryDaoOverride = FakeMemoryDao()
        service.engineFactory = { queue.removeFirstOrNull() ?: FakeEngine() }
        c.create()
        return service
    }

    private fun await(
        desc: String,
        cond: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline && !cond()) {
            Thread.sleep(20)
        }
        assertTrue(cond(), "timed out: $desc")
    }

    private fun standardIntent(
        conv: Long,
        text: String,
        userMsgId: Long = -1L,
    ): Intent =
        Intent(ctx, InferenceService::class.java).apply {
            putExtra("conversation_id", conv)
            putExtra("user_text", text)
            if (userMsgId > 0) putExtra("user_message_id", userMsgId)
        }

    @Test
    fun toolActivityRowAppearsLiveAboveReplyAndIsExcludedFromModelHistory() {
        val convId = 71L
        val userId =
            runBlocking {
                messageDao.upsert(Message(convId, "What is Bitcoin's price?", "user", timestamp = 1_000L))
            }
        val toolStarted = CountDownLatch(1)
        val allowToolFinish = CountDownLatch(1)
        val fake =
            FakeEngine(
                chatWithToolsBehavior = { _, onStart, onEnd, onText ->
                    onStart("web_search")
                    toolStarted.countDown()
                    allowToolFinish.await(10, TimeUnit.SECONDS)
                    onEnd("web_search", "results")
                    onText("Bitcoin is at \$95,000.")
                    ChatResult.Reply("Bitcoin is at \$95,000.", halted = false)
                },
            )
        val service = startService(fake)
        service.onStartCommand(standardIntent(convId, "What is Bitcoin's price?", userId), 0, 1)

        assertTrue(toolStarted.await(10, TimeUnit.SECONDS), "onToolStart should fire")
        val liveOrdered = runBlocking { messageDao.getByConversation(convId) }
        assertEquals(listOf("user", TOOL_ACTIVITY_ROLE, "assistant"), liveOrdered.map { it.role })
        assertEquals("Searching the internet…", liveOrdered[1].text)

        allowToolFinish.countDown()
        await("reply completed") { messageDao.assistantTexts(convId).contains("Bitcoin is at \$95,000.") }

        val finalOrdered = runBlocking { messageDao.getByConversation(convId) }
        assertEquals(listOf("user", TOOL_ACTIVITY_ROLE, "assistant"), finalOrdered.map { it.role })
        assertEquals("Searched the internet", finalOrdered[1].text)
        assertEquals("Bitcoin is at \$95,000.", finalOrdered[2].text)

        // Follow-up turn must strictly exclude role == "tool_activity" from HistoryTurn.
        fake.lastRequest = null
        fake.chatWithToolsBehavior = null
        val followUpId =
            runBlocking {
                messageDao.upsert(Message(convId, "Thanks!", "user", timestamp = 5_000L))
            }
        service.onStartCommand(standardIntent(convId, "Thanks!", followUpId), 0, 2)
        await("follow-up request") { fake.lastRequest != null }
        val history = assertNotNull(fake.lastRequest).history
        assertEquals(listOf("What is Bitcoin's price?", "Bitcoin is at \$95,000."), history.map { it.text })
    }

    @Test
    fun haltedTurnRemovesToolActivityRow() {
        val convId = 72L
        val fake =
            FakeEngine(
                chatWithToolsBehavior = { _, onStart, _, _ ->
                    onStart("get_contacts")
                    ChatResult.Reply("partial", halted = true)
                },
            )
        val service = startService(fake)
        service.onStartCommand(standardIntent(convId, "Who is Alice?"), 0, 1)
        await("halted cleanup") {
            fake.lastRequest != null && runBlocking { messageDao.getByConversation(convId) }.isEmpty()
        }
        assertTrue(runBlocking { messageDao.getByConversation(convId) }.isEmpty())
    }
}
