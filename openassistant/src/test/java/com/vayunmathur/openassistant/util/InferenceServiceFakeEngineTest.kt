package com.vayunmathur.openassistant.util

// FIXTURE RELATIVE-TIME EXCEPTION: timestamps are seeded relative to the wall clock the code under test reads internally, so the fresh/expired/relative-time branch under test keeps its meaning; a fixed past instant would silently change that branch.

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.vayunmathur.openassistant.data.Conversation
import com.vayunmathur.openassistant.data.ConversationDao
import com.vayunmathur.openassistant.data.Memory
import com.vayunmathur.openassistant.data.MemoryDao
import com.vayunmathur.openassistant.data.Message
import com.vayunmathur.openassistant.data.MessageDao
import com.vayunmathur.openassistant.domain.ParsedToolCall
import com.vayunmathur.openassistant.platform.AssistantTools
import com.vayunmathur.openassistant.platform.ChatRequest
import com.vayunmathur.openassistant.platform.ChatResult
import com.vayunmathur.openassistant.platform.MamlChatEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class InferenceServiceFakeEngineTest {

    class FakeMessageDao : MessageDao {
        val messages = mutableListOf<Message>()
        private var nextId = 1L
        override suspend fun upsert(value: Message): Long = synchronized(this) {
            val id = if (value.id == 0L) nextId++ else value.id
            messages.removeAll { it.id == id }
            messages += value.copy(id = id)
            id
        }
        override suspend fun getById(id: Long): Message? = synchronized(this) {
            messages.firstOrNull { it.id == id }
        }
        override suspend fun getByConversation(conversationId: Long): List<Message> = synchronized(this) {
            messages.filter { it.conversationId == conversationId }.sortedBy { it.timestamp }
        }
        override fun getByConversationFlow(conversationId: Long): Flow<List<Message>> = synchronized(this) {
            MutableStateFlow(messages.filter { it.conversationId == conversationId })
        }
        override suspend fun deleteById(id: Long) {
            synchronized(this) { messages.removeAll { it.id == id } }
        }
        override suspend fun delete(value: Message): Int = synchronized(this) {
            if (messages.removeAll { it.id == value.id }) 1 else 0
        }
        fun assistantTexts(conv: Long) = synchronized(this) {
            messages.filter { it.conversationId == conv && it.role == "assistant" }.map { it.text }
        }
    }

    class FakeConversationDao : ConversationDao {
        val conversations = mutableListOf<Conversation>()
        private var nextId = 1L
        override suspend fun upsert(value: Conversation): Long = synchronized(this) {
            val id = if (value.id == 0L) nextId++ else value.id
            conversations.removeAll { it.id == id }; conversations += value.copy(id = id); id
        }
        override suspend fun getById(id: Long): Conversation? = synchronized(this) {
            conversations.firstOrNull { it.id == id }
        }
        override fun getByIdFlow(id: Long): Flow<Conversation?> = synchronized(this) {
            MutableStateFlow(conversations.firstOrNull { it.id == id })
        }
        override fun getAllFlow(): Flow<List<Conversation>> = synchronized(this) {
            MutableStateFlow(conversations.toList())
        }
        override suspend fun delete(value: Conversation): Int = synchronized(this) {
            if (conversations.removeAll { it.id == value.id }) 1 else 0
        }
    }

    class FakeMemoryDao : MemoryDao {
        val memories = mutableListOf<Memory>()
        private var nextId = 1L
        override suspend fun upsert(value: Memory): Long {
            val id = if (value.id == 0L) nextId++ else value.id
            memories.removeAll { it.id == id }; memories += value.copy(id = id); return id
        }
        override fun getAllFlow(): Flow<List<Memory>> = MutableStateFlow(memories.toList())
        override suspend fun getAll(): List<Memory> = memories.toList()
        override suspend fun deleteById(id: Long) { memories.removeAll { it.id == id } }
        override suspend fun delete(value: Memory): Int =
            if (memories.removeAll { it.id == value.id }) 1 else 0
    }

    class FakeEngine(
        var chatBehavior: suspend (ChatRequest, (String) -> Boolean) -> ChatResult = { _, _ -> ChatResult.Reply("default reply", false) },
        var chatWithToolsBehavior: (
            suspend (
                ChatRequest,
                suspend (ParsedToolCall) -> Unit,
                suspend (ParsedToolCall, String) -> Unit,
                (String) -> Boolean,
            ) -> ChatResult
        )? = null,
        var extractBehavior: (String, (String) -> Boolean) -> String? = { _, _ -> null },
        var loadBehavior: suspend () -> Boolean = { true },
        var closeAwaitBehavior: (suspend () -> Unit)? = null,
    ) : MamlChatEngine(File("/nonexistent-model")) {
        var closed = false
        var lastRequest: ChatRequest? = null
        override suspend fun load(): Boolean = loadBehavior()
        override suspend fun loadError(): String? = null
        override suspend fun chat(
            request: ChatRequest,
            tools: AssistantTools,
            onToolStart: suspend (ParsedToolCall) -> Unit,
            onToolEnd: suspend (ParsedToolCall, String) -> Unit,
            onText: (String) -> Boolean,
        ): ChatResult {
            lastRequest = request
            return chatWithToolsBehavior?.invoke(request, onToolStart, onToolEnd, onText)
                ?: chatBehavior(request, onText)
        }
        override suspend fun extract(system: String, userText: String, imagePaths: List<String>, onText: (String) -> Boolean): String? =
            extractBehavior(userText, onText)
        override suspend fun closeAndAwait() {
            close()
            closeAwaitBehavior?.invoke()
        }
        override fun close() { closed = true }
    }

    class CapturingReceiver : ResultReceiver(Handler(Looper.getMainLooper())) {
        val results = mutableListOf<Pair<Int, Bundle?>>()
        val latch = CountDownLatch(1)
        override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
            synchronized(results) { results += resultCode to resultData }; latch.countDown()
        }
    }

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val messageDao = FakeMessageDao()
    private val conversationDao = FakeConversationDao()
    private val engines = mutableListOf<FakeEngine>()
    private var engineQueue = mutableListOf<FakeEngine>()
    private val clock = AtomicLong(System.currentTimeMillis())
    private var controller: org.robolectric.android.controller.ServiceController<InferenceService>? = null

    @AfterTest fun tearDown() {
        InferenceService.halt = false; InferenceService.newTitle = null
        try { controller?.destroy() } catch (_: Exception) {}
    }

    private fun startService(vararg fakes: FakeEngine): InferenceService {
        engines.clear(); engineQueue = fakes.toMutableList(); engines += fakes
        val c = Robolectric.buildService(InferenceService::class.java)
        controller = c
        val service = c.get()
        service.messageDaoOverride = messageDao
        service.conversationDaoOverride = conversationDao
        service.memoryDaoOverride = FakeMemoryDao()
        service.nowMillis = { clock.get() }
        service.engineFactory = {
            val next = engineQueue.removeFirstOrNull()
            if (next != null) next else FakeEngine().also { engines += it }
        }
        c.create()
        return service
    }

    private fun await(desc: String, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline && !cond()) { Thread.sleep(25) }
        assertTrue(cond(), "timed out: $desc")
    }

    private fun standardIntent(conv: Long, text: String): Intent = Intent(ctx, InferenceService::class.java).apply {
        putExtra("conversation_id", conv); putExtra("user_text", text)
    }

    @Test fun standardInferenceStoresReplyAndTitle() {
        kotlinx.coroutines.runBlocking { conversationDao.upsert(Conversation("Old", id = 7L)) }
        val fake = FakeEngine(chatBehavior = { req, onText ->
            onText("Hello world"); InferenceService.newTitle = "Greeting"
            ChatResult.Reply("Hello world", halted = false)
        })
        val service = startService(fake)
        service.onStartCommand(standardIntent(7L, "hi there"), 0, 1)
        await("reply stored") { messageDao.assistantTexts(7L).contains("Hello world") }
        await("title flushed") { kotlinx.coroutines.runBlocking { conversationDao.getById(7L)?.title } == "Greeting" }
        val req = assertNotNull(fake.lastRequest)
        assertEquals("hi there", req.userText)
        assertTrue(req.system.contains("helpful Android assistant") || req.system.isNotBlank())
        assertNull(InferenceService.newTitle)
    }

    @Test fun historyExcludesJustSentDuplicateButKeepsOlder() {
        val now = System.currentTimeMillis()
        kotlinx.coroutines.runBlocking {
            messageDao.upsert(Message(9L, "repeat", "user", timestamp = now))
            messageDao.upsert(Message(9L, "repeat", "user", timestamp = now - 60_000))
            messageDao.upsert(Message(9L, "earlier answer", "assistant", timestamp = now - 50_000))
        }
        val fake = FakeEngine()
        val service = startService(fake)
        service.onStartCommand(standardIntent(9L, "repeat"), 0, 1)
        await("reply") { fake.lastRequest != null && messageDao.assistantTexts(9L).contains("default reply") }
        val history = assertNotNull(fake.lastRequest).history
        // Only the older duplicate and the assistant turn remain (2 of 3).
        assertEquals(2, history.size)
        assertTrue(history.any { it.text == "earlier answer" && !it.fromUser })
    }

    // A second message sent while the first still waits for the engine (cold
    // start, or a reply still streaming) is already in the DB when the first
    // job loads history. It belongs to the next job: it must not appear as a
    // history turn before its own reply, nor again as that job's history.
    @Test fun queuedSecondMessageDoesNotLeakIntoFirstTurn() {
        val now = System.currentTimeMillis()
        var firstId = 0L
        var secondId = 0L
        kotlinx.coroutines.runBlocking {
            firstId = messageDao.upsert(Message(41L, "first question", "user", timestamp = now - 2_000))
            secondId = messageDao.upsert(Message(41L, "second question", "user", timestamp = now - 1_000))
        }
        val fake = FakeEngine()
        val service = startService(fake)
        val firstIntent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("conversation_id", 41L); putExtra("user_text", "first question")
            putExtra("user_message_id", firstId)
        }
        service.onStartCommand(firstIntent, 0, 1)
        await("first reply") { fake.lastRequest != null && messageDao.assistantTexts(41L).contains("default reply") }
        val firstRequest = assertNotNull(fake.lastRequest)
        assertEquals("first question", firstRequest.userText)
        assertTrue(
            firstRequest.history.isEmpty(),
            "queued second message must not leak into the first turn: ${firstRequest.history}",
        )

        fake.lastRequest = null
        val secondIntent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("conversation_id", 41L); putExtra("user_text", "second question")
            putExtra("user_message_id", secondId)
        }
        service.onStartCommand(secondIntent, 0, 2)
        await("second reply") { fake.lastRequest != null }
        val secondRequest = assertNotNull(fake.lastRequest)
        assertEquals("second question", secondRequest.userText)
        assertEquals(
            listOf("first question", "default reply"),
            secondRequest.history.map { it.text },
            "second turn keeps the first exchange, in order, with no duplicate of itself",
        )
    }

    @Test fun haltedReplyDeletesPlaceholder() {
        val fake = FakeEngine(chatBehavior = { _, _ -> ChatResult.Reply("partial", halted = true) })
        val service = startService(fake)
        service.onStartCommand(standardIntent(3L, "stop"), 0, 1)
        await("placeholder gone") { messageDao.assistantTexts(3L).isEmpty() && engines.isNotEmpty() }
        Thread.sleep(300)
        assertTrue(messageDao.assistantTexts(3L).isEmpty())
        assertTrue(!InferenceService.halt)
    }

    @Test fun hangingStreamTimesOutToErrorAndLoopSurvives() {
        val fake = FakeEngine(chatBehavior = { _, _ ->
            kotlinx.coroutines.delay(60_000)
            ChatResult.Reply("never arrives", false)
        })
        val service = startService(fake)
        service.standardInferenceTimeoutMillis = 300L
        service.onStartCommand(standardIntent(21L, "hang"), 0, 1)
        await("timeout error replaces placeholder") {
            messageDao.assistantTexts(21L).any { it.contains("timed out", ignoreCase = true) }
        }
        assertTrue(messageDao.assistantTexts(21L).none { it == "..." }, "placeholder must not survive a hang")
        // The job loop must still process the next turn after a timeout.
        fake.chatBehavior = { _, _ -> ChatResult.Reply("back again", false) }
        service.onStartCommand(standardIntent(21L, "again"), 0, 2)
        await("loop survives timeout") { messageDao.assistantTexts(21L).contains("back again") }
    }

    @Test fun streamingTimeoutIsNotOverwrittenByLateWriterFlush() {
        val fake = FakeEngine(chatBehavior = { _, onText ->
            onText("partial streamed text")
            kotlinx.coroutines.delay(60_000)
            ChatResult.Reply("never arrives", false)
        })
        val service = startService(fake)
        service.standardInferenceTimeoutMillis = 250L
        service.onStartCommand(standardIntent(23L, "stream then hang"), 0, 1)
        await("timeout error stored") {
            messageDao.assistantTexts(23L).any { it.contains("timed out", ignoreCase = true) }
        }
        // Give any stray writer ticks time to fire; the timeout error must stay intact.
        Thread.sleep(300)
        val finalTexts = messageDao.assistantTexts(23L)
        assertEquals(1, finalTexts.size, "expected single terminal message, got $finalTexts")
        assertTrue(finalTexts.single().contains("timed out", ignoreCase = true), "writer overwrote timeout: $finalTexts")
    }

    @Test fun blankReplyResolvesPlaceholderToError() {
        val fake = FakeEngine(chatBehavior = { _, _ -> ChatResult.Reply("", false) })
        val service = startService(fake)
        service.onStartCommand(standardIntent(22L, "blank"), 0, 1)
        await("empty-reply error replaces placeholder") {
            messageDao.assistantTexts(22L).any { it.contains("empty reply", ignoreCase = true) }
        }
        assertTrue(messageDao.assistantTexts(22L).none { it == "..." })
    }

    @Test fun tooLongUpdatesPlaceholderWithError() {
        val fake = FakeEngine(chatBehavior = { _, _ -> ChatResult.TooLong })
        val service = startService(fake)
        service.onStartCommand(standardIntent(4L, "long"), 0, 1)
        await("too long message") { messageDao.assistantTexts(4L).any { it.contains("too long") } }
    }

    @Test fun unavailableRetriesWithFreshEngine() {
        val first = FakeEngine(chatBehavior = { _, _ -> ChatResult.Unavailable })
        val second = FakeEngine(chatBehavior = { _, _ -> ChatResult.Reply("recovered", false) })
        val service = startService(first, second)
        service.onStartCommand(standardIntent(5L, "retry me"), 0, 1)
        await("recovered") { messageDao.assistantTexts(5L).contains("recovered") }
        assertTrue(first.closed, "failed engine must be closed before retry")
    }

    @Test fun retryAwaitsFailedEngineTeardownBeforeLoadingReplacement() {
        // Regression: fire-and-forget async close() let retry call ensureEngineInitialized() while
        // the old native Gemma4Handle was still alive on its shutdown thread, handing back a dead
        // VK_ERROR_DEVICE_LOST VkDevice and overlapping ~1.5 GB GPU allocations.
        val teardownDone = java.util.concurrent.atomic.AtomicBoolean(false)
        val sawTeardownComplete = java.util.concurrent.atomic.AtomicBoolean(false)
        val first = FakeEngine(
            chatBehavior = { _, _ -> ChatResult.Unavailable },
            closeAwaitBehavior = {
                kotlinx.coroutines.delay(100)
                teardownDone.set(true)
            },
        )
        val second = FakeEngine(
            loadBehavior = {
                sawTeardownComplete.set(teardownDone.get())
                true
            },
            chatBehavior = { _, _ -> ChatResult.Reply("clean retry", false) },
        )
        val service = startService(first, second)
        service.onStartCommand(standardIntent(51L, "hello"), 0, 1)
        await("clean retry stored") { messageDao.assistantTexts(51L).contains("clean retry") }
        assertTrue(first.closed, "failed engine must be closed")
        assertTrue(sawTeardownComplete.get(), "replacement load must wait for old engine teardown")
    }

    @Test fun failingTwiceStoresErrorMessage() {
        val boom = { _: ChatRequest, _: (String) -> Boolean -> throw IllegalStateException("boom-native") }
        val service = startService(FakeEngine(chatBehavior = boom), FakeEngine(chatBehavior = boom))
        service.onStartCommand(standardIntent(6L, "fail"), 0, 1)
        await("error stored") { messageDao.assistantTexts(6L).any { it.contains("boom-native") } }
    }

    @Test fun intentInferenceStreamsValidJsonEarly() {
        val receiver = CapturingReceiver()
        val schema = """{"type":"object","properties":{"name":{"type":"string"}},"required":["name"]}"""
        val fake = FakeEngine(extractBehavior = { _, onText -> onText("""{"name":"Ada"}"""); """{"name":"Ada"}""" })
        val service = startService(fake)
        val intent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("user_text", "extract"); putExtra("schema", schema); putExtra("RECEIVER", receiver)
        }
        service.onStartCommand(intent, 0, 1)
        assertTrue(receiver.latch.await(15, TimeUnit.SECONDS), "receiver should get result")
        val (code, data) = synchronized(receiver.results) { receiver.results.first() }
        assertEquals(0, code); assertEquals("""{"name":"Ada"}""", data?.getString("json_result"))
    }

    @Test fun badReceiverExtraDoesNotCrashService() {
        // Regression: a foreign/mistyped RECEIVER extra (the sdk:openassistant
        // SecureResultReceiver subclass the OA app cannot unmarshal arrived
        // this way and killed the process in onStartCommand) must be dropped,
        // not crash the service. A mistyped extra stands in for the
        // ClassNotFound parcel failure, which Robolectric cannot reproduce
        // with every class on one classpath.
        val service = startService(FakeEngine())
        val intent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("user_text", "extract")
            putExtra("schema", "{}")
            putExtra("RECEIVER", "not-a-receiver")
        }
        assertEquals(android.app.Service.START_NOT_STICKY, service.onStartCommand(intent, 0, 1))
    }

    @Test fun badExtraWithGoodReceiverGetsErrorResult() {
        val receiver = CapturingReceiver()
        val service = startService(FakeEngine())
        val intent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("user_text", "extract")
            putExtra("schema", "{}")
            putExtra("RECEIVER", receiver)
            // A mistyped extra (a String where a Uri list belongs): reading
            // it must fail in the service, which then answers on the good
            // receiver instead of crashing.
            putExtra("image_uris", "not-a-uri-list")
        }
        assertEquals(android.app.Service.START_NOT_STICKY, service.onStartCommand(intent, 0, 1))
        assertTrue(receiver.latch.await(15, TimeUnit.SECONDS), "receiver should get an error result")
        val (code, data) = synchronized(receiver.results) { receiver.results.first() }
        assertEquals(-1, code)
        // Robolectric's Bundle returns null for a mistyped extra instead of
        // throwing, so the request may fail downstream rather than at read
        // time; either way it must end in an error result, never a crash.
        assertTrue(data?.getString("error")!!.isNotBlank())
    }

    @Test fun intentInferenceRejectsWronglyTypedFields() {
        // The schema says "name" is a string; a numeric name must not be
        // delivered to the caller as a successful extraction.
        val receiver = CapturingReceiver()
        val schema = """{"type":"object","properties":{"name":{"type":"string"}},"required":["name"]}"""
        val fake = FakeEngine(extractBehavior = { _, onText -> onText("""{"name":123}"""); """{"name":123}""" })
        val service = startService(fake)
        val intent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("user_text", "extract"); putExtra("schema", schema); putExtra("RECEIVER", receiver)
        }
        service.onStartCommand(intent, 0, 1)
        assertTrue(receiver.latch.await(15, TimeUnit.SECONDS), "receiver should get an error result")
        assertEquals(-1, synchronized(receiver.results) { receiver.results.first().first })
    }

    @Test fun intentInferenceSchemaMismatchAndNullReplyError() {
        val receiver = CapturingReceiver()
        val schema = """{"type":"object","properties":{"name":{"type":"string"}},"required":["name"]}"""
        val fake = FakeEngine(extractBehavior = { _, _ -> "not json at all" })
        val service = startService(fake)
        val intent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("user_text", "x"); putExtra("schema", schema); putExtra("RECEIVER", receiver)
        }
        service.onStartCommand(intent, 0, 1)
        assertTrue(receiver.latch.await(15, TimeUnit.SECONDS))
        assertEquals(-1, synchronized(receiver.results) { receiver.results.first().first })

        val receiver2 = CapturingReceiver()
        val service2Engine = FakeEngine(extractBehavior = { _, _ -> null })
        // Second service instance shares DAOs; queue a null-reply intent on the same service by swapping factory is not possible,
        // so use the running service's next engine: enqueue another intent after replacing behavior of the live fake.
        fake.extractBehavior = { _, _ -> null }
        val intent2 = Intent(ctx, InferenceService::class.java).apply {
            putExtra("user_text", "y"); putExtra("schema", schema); putExtra("RECEIVER", receiver2)
        }
        service.onStartCommand(intent2, 0, 2)
        assertTrue(receiver2.latch.await(15, TimeUnit.SECONDS))
        assertEquals(-1, synchronized(receiver2.results) { receiver2.results.first().first })
        assertNotNull(service2Engine)
    }

    @Test fun expiredIntentIsDiscardedWithError() {
        val release = CountDownLatch(1)
        val blocker = FakeEngine(chatBehavior = { _, _ ->
            release.await(10, TimeUnit.SECONDS); ChatResult.Reply("done", false)
        })
        val receiver = CapturingReceiver()
        val schema = """{"type":"object"}"""
        val service = startService(blocker)
        service.onStartCommand(standardIntent(11L, "block"), 0, 1)
        val intent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("user_text", "late"); putExtra("schema", schema); putExtra("RECEIVER", receiver)
        }
        service.onStartCommand(intent, 0, 2)
        // Let the intent job enqueue, then jump the clock past the TTL and release the blocker.
        Thread.sleep(500)
        clock.addAndGet(60_000)
        release.countDown()
        assertTrue(receiver.latch.await(15, TimeUnit.SECONDS), "expired job should notify receiver")
        val (code, data) = synchronized(receiver.results) { receiver.results.first() }
        assertEquals(-1, code)
        assertTrue(data?.getString("error")!!.isNotBlank())
    }

    @Test fun onDestroyClosesEngine() {
        val fake = FakeEngine()
        startService(fake)
        // Force engine creation through a standard job.
        val service = controller!!.get()
        service.onStartCommand(standardIntent(12L, "hi"), 0, 1)
        await("reply") { messageDao.assistantTexts(12L).isNotEmpty() }
        controller!!.destroy()
        assertTrue(fake.closed)
        controller = null
    }

    @Test fun imageUrisAreCopiedIntoRequest() {
        val uri = android.net.Uri.parse("content://test/chat-image")
        org.robolectric.Shadows.shadowOf(ctx.contentResolver)
            .registerInputStream(uri, java.io.ByteArrayInputStream(byteArrayOf(9, 8, 7)))
        val fake = FakeEngine()
        val service = startService(fake)
        val intent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("conversation_id", 13L); putExtra("user_text", "look")
            putParcelableArrayListExtra("image_uris", arrayListOf(uri))
            putExtra("image_paths", arrayOf("/static/a.jpg"))
        }
        service.onStartCommand(intent, 0, 1)
        await("request captured") { fake.lastRequest != null }
        val paths = assertNotNull(fake.lastRequest).imagePaths
        assertEquals(2, paths.size)
        assertEquals("/static/a.jpg", paths[0])
        assertTrue(File(paths[1]).exists(), "copied image should exist: ${paths[1]}")
    }

    // #929: the first message of a conversation, photo attached. The stored
    // user row is minutes old by the time a cold service has loaded the
    // model, so the old 1 s recency window kept it as a text-only history
    // echo and its photo never reached the model. The echo is now excluded
    // by position and the photo rides the current turn.
    @Test fun firstMessagePhotoSurvivesSlowServiceStart() {
        val now = System.currentTimeMillis()
        kotlinx.coroutines.runBlocking {
            messageDao.upsert(
                Message(31L, "what is in this photo?", "user", imagePaths = listOf("/photos/first.jpg"), timestamp = now - 300_000),
            )
        }
        val fake = FakeEngine()
        val service = startService(fake)
        val intent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("conversation_id", 31L); putExtra("user_text", "what is in this photo?")
            putExtra("image_paths", arrayOf("/photos/first.jpg"))
        }
        service.onStartCommand(intent, 0, 1)
        await("reply") { fake.lastRequest != null && messageDao.assistantTexts(31L).contains("default reply") }
        val req = assertNotNull(fake.lastRequest)
        assertTrue(req.history.isEmpty(), "just-sent echo must not reappear as history: ${req.history}")
        assertEquals(listOf("/photos/first.jpg"), req.imagePaths)
        assertEquals("what is in this photo?", req.userText)
    }

    // #929: a photo attached to an earlier message stays part of the
    // conversation — HistoryTurn carries imagePaths from the stored row, so
    // a later text-only follow-up still reaches the model with the photo as
    // a vision input on its original turn.
    @Test fun earlierPhotoIsCarriedIntoLaterTurnHistory() {
        val now = System.currentTimeMillis()
        kotlinx.coroutines.runBlocking {
            messageDao.upsert(
                Message(32L, "what is in this photo?", "user", imagePaths = listOf("/photos/first.jpg"), timestamp = now - 300_000),
            )
            messageDao.upsert(Message(32L, "a dog on a beach", "assistant", timestamp = now - 290_000))
            messageDao.upsert(Message(32L, "what colour is it?", "user", timestamp = now))
        }
        val fake = FakeEngine()
        val service = startService(fake)
        service.onStartCommand(standardIntent(32L, "what colour is it?"), 0, 1)
        await("reply") { fake.lastRequest != null && messageDao.assistantTexts(32L).contains("default reply") }
        val req = assertNotNull(fake.lastRequest)
        assertEquals(2, req.history.size)
        val photoTurn = req.history.first()
        assertTrue(photoTurn.fromUser)
        assertEquals("what is in this photo?", photoTurn.text)
        assertEquals(listOf("/photos/first.jpg"), photoTurn.imagePaths)
        assertTrue(req.imagePaths.isEmpty(), "follow-up sent no new photo: ${req.imagePaths}")
    }

    @Test fun customSystemPromptIsUsed() {
        kotlinx.coroutines.runBlocking {
            com.vayunmathur.library.util.DataStoreUtils.getInstance(ctx)
                .setString(InferenceService.KEY_SYSTEM_PROMPT, "CUSTOM PROMPT XYZ")
        }
        val fake = FakeEngine()
        val service = startService(fake)
        service.onStartCommand(standardIntent(14L, "prompt check"), 0, 1)
        await("request") { fake.lastRequest != null }
        val system = assertNotNull(fake.lastRequest).system
        assertTrue(system.startsWith(InferenceService.DEFAULT_SYSTEM_PROMPT))
        assertTrue(system.contains("Additional user instructions:\nCUSTOM PROMPT XYZ"))
        assertTrue(system.contains("a2ui") || system.length > InferenceService.DEFAULT_SYSTEM_PROMPT.length)
        kotlinx.coroutines.runBlocking {
            com.vayunmathur.library.util.DataStoreUtils.getInstance(ctx)
                .setString(InferenceService.KEY_SYSTEM_PROMPT, "")
        }
    }

    // Regression: an intent generation that never returns (native call
    // blocked, ignoring cancellation) used to leave the caller waiting
    // until its own, shorter timeout: the 45 s service timeout only
    // wrapped generation and the job-loop catch only logged. Every intent
    // must now end in exactly one reply — here the timeout error.
    @Test fun hangingIntentExtractionStillRepliesWithTimeoutError() {
        val receiver = CapturingReceiver()
        val schema = """{"type":"object","properties":{"name":{"type":"string"}},"required":["name"]}"""
        val fake = FakeEngine(extractBehavior = { _, _ -> Thread.sleep(5_000); """{"name":"Ada"}""" })
        val service = startService(fake)
        service.intentInferenceTimeoutMillis = 300L
        val intent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("user_text", "extract"); putExtra("schema", schema); putExtra("RECEIVER", receiver)
            putExtra("image_paths", arrayOf("/tmp/page-1.png"))
        }
        service.onStartCommand(intent, 0, 1)
        assertTrue(receiver.latch.await(15, TimeUnit.SECONDS), "hanging extraction must still reply")
        val (code, data) = synchronized(receiver.results) { receiver.results.first() }
        assertEquals(-1, code)
        assertTrue(data?.getString("error")!!.contains("timed out", ignoreCase = true), data.getString("error"))
    }

    // Regression: engine initialisation sat outside the timeout, so a load
    // that hangs blocked the intent on the engine lock forever with no reply.
    @Test fun hangingEngineLoadStillRepliesWithTimeoutError() {
        val receiver = CapturingReceiver()
        val schema = """{"type":"object"}"""
        val fake = FakeEngine(loadBehavior = { kotlinx.coroutines.delay(60_000); true })
        val service = startService(fake)
        service.intentInferenceTimeoutMillis = 300L
        val intent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("user_text", "extract"); putExtra("schema", schema); putExtra("RECEIVER", receiver)
        }
        service.onStartCommand(intent, 0, 1)
        assertTrue(receiver.latch.await(15, TimeUnit.SECONDS), "hanging engine load must still reply")
        val (code, data) = synchronized(receiver.results) { receiver.results.first() }
        assertEquals(-1, code)
        assertTrue(data?.getString("error")!!.isNotBlank())
    }

    // Regression: cancelling ensureEngineInitialized while created.load() is in
    // flight (e.g. onDestroy during cold load) used to skip created.close() and
    // leak both the maml-engine thread and native handle.
    @Test fun cancelledEngineLoadOnDestroyClosesCreatedEngine() {
        val loadStarted = CountDownLatch(1)
        val fake = FakeEngine(loadBehavior = {
            loadStarted.countDown()
            kotlinx.coroutines.delay(60_000)
            true
        })
        startService(fake)
        assertTrue(loadStarted.await(10, TimeUnit.SECONDS), "pre-warm load should begin")
        controller?.destroy()
        controller = null
        await("cancelled engine load must close created engine") { fake.closed }
    }

    // An Error escaping inference (native linkage, OOM) is not an Exception:
    // it must still be converted into an error reply, never logged-and-dropped.
    @Test fun intentErrorEscapingInferenceStillReplies() {
        val receiver = CapturingReceiver()
        val schema = """{"type":"object"}"""
        val fake = FakeEngine(extractBehavior = { _, _ -> throw LinkageError("native boom") })
        val service = startService(fake)
        val intent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("user_text", "extract"); putExtra("schema", schema); putExtra("RECEIVER", receiver)
        }
        service.onStartCommand(intent, 0, 1)
        assertTrue(receiver.latch.await(15, TimeUnit.SECONDS), "escaping Error must still reply")
        assertEquals(-1, synchronized(receiver.results) { receiver.results.first().first })
    }

    // A receiver-bearing request with no schema and no conversation used to
    // be queued nowhere and answered never.
    @Test fun malformedIntentWithReceiverGetsErrorResult() {
        val receiver = CapturingReceiver()
        val service = startService(FakeEngine())
        val intent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("user_text", "extract"); putExtra("RECEIVER", receiver)
        }
        service.onStartCommand(intent, 0, 1)
        assertTrue(receiver.latch.await(15, TimeUnit.SECONDS), "malformed request must still reply")
        val (code, data) = synchronized(receiver.results) { receiver.results.first() }
        assertEquals(-1, code)
        assertTrue(data?.getString("error")!!.isNotBlank())
    }

    @Test fun intentTimeoutBudgetMatchesChatBudget() {
        val service = startService(FakeEngine())
        // Both budgets are the service's own 300 s allowance; the SDK's
        // 330 s default sits above them (pinned in sdk:openassistant tests).
        assertEquals(300_000L, service.intentInferenceTimeoutMillis)
        assertEquals(service.standardInferenceTimeoutMillis, service.intentInferenceTimeoutMillis)
    }

    @Test fun schemaWithoutReceiverFallsBackToStandardJob() {
        val fake = FakeEngine()
        val service = startService(fake)
        val intent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("conversation_id", 15L); putExtra("user_text", "fallback")
            putExtra("schema", """{"type":"object"}""")
        }
        service.onStartCommand(intent, 0, 1)
        await("standard reply") { messageDao.assistantTexts(15L).contains("default reply") }
        assertEquals("fallback", assertNotNull(fake.lastRequest).userText)
    }

    @Test fun wearQueryStripsA2uiBlockAndDiscardsConversationTitle() {
        val receiver = CapturingReceiver()
        val fake = FakeEngine(
            chatBehavior = { req, _ ->
                ConversationTitleRouter.withTarget(req.conversationId) {
                    ConversationTitleRouter.record("Watch Weather Title")
                }
                val reply = "It is 72 degrees.\n```a2ui\n{\"components\":[{\"id\":\"root\",\"component\":\"Text\",\"text\":\"72F\"}]}\n```"
                ChatResult.Reply(reply, halted = false)
            },
        )
        val service = startService(fake)
        val intent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("user_text", "weather"); putExtra(InferenceService.EXTRA_WEAR_QUERY, true); putExtra("RECEIVER", receiver)
        }
        service.onStartCommand(intent, 0, 1)
        assertTrue(receiver.latch.await(15, TimeUnit.SECONDS), "wear query must reply")
        val (code, data) = synchronized(receiver.results) { receiver.results.first() }
        assertEquals(0, code)
        assertEquals("It is 72 degrees.", data?.getString("text_result"))
        assertNull(InferenceService.newTitle, "wear query must not leak title to phone conversations")
    }

    @Test fun wearQueryStopsStreamingAfterTimeout() {
        val receiver = CapturingReceiver()
        val sawStop = java.util.concurrent.atomic.AtomicBoolean(false)
        val fake = FakeEngine(
            chatBehavior = { _, onText ->
                var ticks = 0
                while (ticks++ < 200) {
                    if (!onText("tick $ticks")) {
                        sawStop.set(true)
                        break
                    }
                    Thread.sleep(20)
                }
                ChatResult.Reply("late", halted = sawStop.get())
            },
        )
        val service = startService(fake)
        service.intentInferenceTimeoutMillis = 200L
        val intent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("user_text", "slow wear"); putExtra(InferenceService.EXTRA_WEAR_QUERY, true); putExtra("RECEIVER", receiver)
        }
        service.onStartCommand(intent, 0, 1)
        assertTrue(receiver.latch.await(15, TimeUnit.SECONDS), "timed-out wear query must reply")
        val (code, _) = synchronized(receiver.results) { receiver.results.first() }
        assertEquals(-1, code)
        await("wear onText callback must observe cancellation") { sawStop.get() }
    }

    @Test fun emptyReplyIncludesCompactDiagnostics() {
        val fake = FakeEngine(
            chatBehavior = { _, _ ->
                ChatResult.Reply(
                    text = "",
                    halted = false,
                    diagnostic = "tokens=0, first=-1, stop=106, nan=false, reason=stop, " +
                        "gpu=Adreno 710, dot=false, prefix=false",
                )
            },
        )
        val service = startService(fake)
        service.onStartCommand(standardIntent(88L, "hi"), 0, 1)
        await("empty reply error with diagnostic stored") {
            messageDao.assistantTexts(88L).any {
                it.contains("Empty reply.") && it.contains("gpu=Adreno 710") && it.contains("tokens=0")
            }
        }
    }

    @Test fun validRequestsStillReplyWhenForegroundPromotionIsDisallowed() {
        val receiver = CapturingReceiver()
        val schema = """{"type":"object","properties":{"name":{"type":"string"}},"required":["name"]}"""
        val fake = FakeEngine(
            chatBehavior = { _, _ -> ChatResult.Reply("bg chat reply", false) },
            extractBehavior = { _, onText -> onText("""{"name":"Grace"}"""); """{"name":"Grace"}""" },
        )
        val service = startService(fake)
        service.foregroundPromoter = { false }
        assertEquals(
            android.app.Service.START_NOT_STICKY,
            service.onStartCommand(standardIntent(91L, "hi from background"), 0, 1),
        )
        await("chat reply stored even when FGS disallowed") {
            messageDao.assistantTexts(91L).contains("bg chat reply")
        }
        val extractIntent = Intent(ctx, InferenceService::class.java).apply {
            putExtra("user_text", "extract")
            putExtra("schema", schema)
            putExtra("RECEIVER", receiver)
        }
        assertEquals(
            android.app.Service.START_NOT_STICKY,
            service.onStartCommand(extractIntent, 0, 2),
        )
        assertTrue(receiver.latch.await(15, TimeUnit.SECONDS), "receiver should still get result")
        val (code, data) = synchronized(receiver.results) { receiver.results.first() }
        assertEquals(0, code)
        assertEquals("""{"name":"Grace"}""", data?.getString("json_result"))
    }
}
