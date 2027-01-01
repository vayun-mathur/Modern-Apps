package com.vayunmathur.openassistant.platform

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.ml.Gemma4Handle
import com.vayunmathur.library.ml.Gemma4VisionHandle
import com.vayunmathur.library.ml.Sampling
import com.vayunmathur.openassistant.network.AssistantWebTools
import com.vayunmathur.openassistant.util.InferenceServiceFakeEngineTest
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class MamlChatEngineFakeModelTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    class FakeTextModel(
        var positions: Int = 10,
        var script: (continuation: String, onToken: (String) -> Boolean) -> String? = { _, onToken ->
            onToken("plain answer")
            "plain answer"
        },
    ) : MamlChatEngine.TextModel {
        override val available: Boolean = true
        var prefixLoads = 0
        var prefixOk = true
        var lastPrefix: String? = null
        var generateCalls = 0
        var lastLimit = -1
        var lastTools: List<Gemma4Handle.ToolDeclaration> = emptyList()
        var lastConversation: List<Gemma4Handle.Turn> = emptyList()

        override fun loadPrefix(prefix: String): Boolean {
            prefixLoads++
            lastPrefix = prefix
            return prefixOk
        }

        override fun positionsFor(
            conversation: List<Gemma4Handle.Turn>,
            system: String?,
            tools: List<Gemma4Handle.ToolDeclaration>,
            limit: Int,
        ): Int = positions

        override fun generate(
            conversation: List<Gemma4Handle.Turn>,
            system: String?,
            tools: List<Gemma4Handle.ToolDeclaration>,
            limit: Int,
            continuation: String,
            sampling: Sampling,
            onToken: (String) -> Boolean,
        ): String? {
            generateCalls++
            lastLimit = limit
            lastTools = tools
            lastConversation = conversation
            return script(continuation, onToken)
        }

        override fun close() {}
    }

    private fun engine(model: FakeTextModel): MamlChatEngine {
        val e = MamlChatEngine(File(ctx.cacheDir, "fake-model"))
        e.textModelOpener = { model to null }
        return e
    }

    private fun tools(): AssistantTools = AssistantTools(ctx, InferenceServiceFakeEngineTest.FakeMemoryDao())

    @Test fun loadAndPlainChatReply() =
        runBlocking {
            val fake = FakeTextModel()
            val e = engine(fake)
            assertTrue(e.load())
            assertNull(e.loadError())
            val streamed = mutableListOf<String>()
            val result =
                e.chat(ChatRequest("sys", listOf(HistoryTurn(true, "old q")), "hello"), tools()) { text ->
                    streamed += text
                    true
                }
            assertEquals(ChatResult.Reply("plain answer", halted = false), result)
            assertTrue(streamed.isNotEmpty())
            assertEquals("hello", fake.lastConversation.last().text)
            assertTrue(fake.lastTools.isNotEmpty(), "tool declarations should reach the model")
            e.close()
        }

    @Test fun toolCallRoundTripsThroughLoop() =
        runBlocking {
            var calls = 0
            val fake =
                FakeTextModel(script = { continuation, onToken ->
                    calls++
                    if (calls == 1) {
                        "<|tool_call>call:get_memories{}<tool_call|>"
                    } else {
                        assertTrue(continuation.contains("get_memories") || continuation.isNotEmpty())
                        onToken("you have no memories")
                        "you have no memories"
                    }
                })
            val e = engine(fake)
            val result = e.chat(ChatRequest("sys", emptyList(), "what do you know?"), tools()) { true }
            assertEquals(ChatResult.Reply("you have no memories", halted = false), result)
            assertEquals(2, calls)
            e.close()
        }

    @Test fun toolRoundTripEmitsProgressBeforeFinalText() =
        runBlocking {
            var calls = 0
            val fake =
                FakeTextModel(script = { continuation, onToken ->
                    calls++
                    if (calls == 1) {
                        "<|tool_call>call:get_memories{}<tool_call|>"
                    } else {
                        onToken("you have no memories")
                        "you have no memories"
                    }
                })
            val e = engine(fake)
            val events = mutableListOf<String>()
            val shown = mutableListOf<String>()
            val result =
                e.chat(
                    ChatRequest("sys", emptyList(), "what do you know?"),
                    tools(),
                    onToolStart = { call -> events += "start:${call.name}" },
                    onToolEnd = { call, _ -> events += "end:${call.name}" },
                ) { text ->
                    shown += text
                    true
                }
            assertEquals(ChatResult.Reply("you have no memories", halted = false), result)
            assertEquals(listOf("start:get_memories", "end:get_memories"), events)
            assertEquals("you have no memories", shown.last())
            e.close()
        }

    @Test fun renderUiCallAttachesA2uiFenceToReply() =
        runBlocking {
            var calls = 0
            val uiJson = """{"components":[{"id":"root","component":"Text","text":"Pick one"}]}"""
            val quoted = "<|\"|>" + uiJson + "<|\"|>"
            val fake =
                FakeTextModel(script = { _, onToken ->
                    calls++
                    if (calls == 1) {
                        "<|tool_call>call:render_ui{components_json:$quoted}<tool_call|>"
                    } else {
                        onToken("here you go")
                        "here you go"
                    }
                })
            val e = engine(fake)
            val toolSet = tools()
            val result = e.chat(ChatRequest("sys", emptyList(), "show a card"), toolSet) { true }
            assertTrue(result is ChatResult.Reply, "$result")
            val text = (result as ChatResult.Reply).text
            assertTrue(text.contains("here you go"), text)
            assertTrue(text.contains("```a2ui"), text)
            assertTrue(text.contains("Pick one"), text)
            assertEquals(2, calls)
            // The stash was consumed by the engine, exactly once.
            assertEquals(null, toolSet.pendingRenderUi)
            e.close()
        }

    @Test fun haltedTurnDiscardsRenderedUiSoNextReplyHasNoStaleCard() =
        runBlocking {
            var calls = 0
            val uiJson = """{"components":[{"id":"root","component":"Text","text":"Pick one"}]}"""
            val quoted = "<|\"|>" + uiJson + "<|\"|>"
            val fake =
                FakeTextModel(script = { _, onToken ->
                    calls++
                    if (calls == 1) {
                        "<|tool_call>call:render_ui{components_json:$quoted}<tool_call|>"
                    } else {
                        onToken("here you go")
                        "here you go"
                    }
                })
            val e = engine(fake)
            val toolSet = tools()
            val halted = e.chat(ChatRequest("sys", emptyList(), "show a card"), toolSet) { false }
            assertTrue(halted is ChatResult.Reply && halted.halted, "$halted")
            assertEquals(null, toolSet.pendingRenderUi)
            fake.script = { _, onToken ->
                onToken("plain answer")
                "plain answer"
            }
            val next = e.chat(ChatRequest("sys", emptyList(), "thanks"), toolSet) { true }
            assertEquals(ChatResult.Reply("plain answer", halted = false), next)
            e.close()
        }

    @Test fun pendingConfirmationDiscardsRenderedUiSoFollowUpHasNoStaleCard() =
        runBlocking {
            org.robolectric.Shadows.shadowOf(ctx.packageManager).addActivityIfNotPresent(
                android.content.ComponentName(
                    "com.vayunmathur.communicate",
                    "com.vayunmathur.communicate.intents.SendMessageIntent",
                ),
            )
            var calls = 0
            val quoted = { s: String -> "<|\"|>" + s + "<|\"|>" }
            val fake =
                FakeTextModel(script = { _, onToken ->
                    calls++
                    when (calls) {
                        1 -> "<|tool_call>call:draft_message{address:${quoted(
                            "+15551234",
                        )},line:${quoted("Sim")},body:${quoted("Running late")}}<tool_call|>"
                        2 -> "<|tool_call>call:send_message_v2{address:${quoted(
                            "+15551234",
                        )},line:${quoted("Sim")},body:${quoted("Running late")}}<tool_call|>"
                        else -> {
                            onToken("ok")
                            "ok"
                        }
                    }
                })
            val e = engine(fake)
            val toolSet = tools()
            val result = e.chat(ChatRequest("sys", emptyList(), "text Ann I'm late"), toolSet) { true }
            assertTrue(result is ChatResult.Pending, "$result")
            assertEquals(null, toolSet.pendingRenderUi)
            fake.script = { _, onToken ->
                onToken("sent")
                "sent"
            }
            val next = e.chat(ChatRequest("sys", emptyList(), "thanks"), toolSet) { true }
            assertEquals(ChatResult.Reply("sent", halted = false), next)
            e.close()
        }

    @Test fun sendMessageScriptGatesAndCancelNeverExecutes() =
        runBlocking {
            org.robolectric.Shadows.shadowOf(ctx.packageManager).addActivityIfNotPresent(
                android.content.ComponentName(
                    "com.vayunmathur.communicate",
                    "com.vayunmathur.communicate.intents.SendMessageIntent",
                ),
            )
            var calls = 0
            val quoted = { s: String -> "<|\"|>" + s + "<|\"|>" }
            val fake =
                FakeTextModel(script = { _, onToken ->
                    calls++
                    when (calls) {
                        1 -> "<|tool_call>call:draft_message{address:${quoted(
                            "+15551234",
                        )},line:${quoted("Sim")},body:${quoted("Running late")}}<tool_call|>"
                        2 -> "<|tool_call>call:send_message_v2{address:${quoted(
                            "+15551234",
                        )},line:${quoted("Sim")},body:${quoted("Running late")}}<tool_call|>"
                        else -> {
                            onToken("ok")
                            "ok"
                        }
                    }
                })
            val e = engine(fake)
            val toolSet = tools()
            val result = e.chat(ChatRequest("sys", emptyList(), "text Ann I'm late"), toolSet) { true }
            // The write gated: the loop stopped at the confirmation, nothing sent.
            assertTrue(result is ChatResult.Pending, "$result")
            val pendingId = (result as ChatResult.Pending).pendingId
            assertEquals(2, calls)
            // Cancel path (host removes the pending call): a later confirm attempt
            // finds nothing and the handler never runs.
            toolSet.removePending(pendingId)
            assertEquals("Error: pending tool call not found", toolSet.invokeConfirmed(pendingId))
            assertEquals(
                "Error: confirmation required for send_message_v2",
                toolSet.invoke(
                    com.vayunmathur.openassistant.domain.ParsedToolCall(
                        "send_message_v2",
                        mapOf("address" to "+15551234", "line" to "Sim", "body" to "Running late"),
                    ),
                ),
            )
            e.close()
        }

    @Test fun orderFoodScriptRunsFindMenuCartPrepareHandoff() =
        runBlocking {
            var calls = 0
            val quoted = { s: String -> "<|\"|>" + s + "<|\"|>" }
            val script =
                listOf(
                    "<|tool_call>call:find_restaurants{query:${quoted("sushi")},lat:37.0,lng:-122.0}<tool_call|>",
                    "<|tool_call>call:get_restaurant_menu{merchant_id:7}<tool_call|>",
                    "<|tool_call>call:food_set_cart{merchant_id:7,items_json:${quoted(
                        "[{\"itemId\":1,\"qty\":2}]",
                    )}}<tool_call|>",
                    "<|tool_call>call:food_prepare_order{merchant_id:7}<tool_call|>",
                    "<|tool_call>call:place_food_order{merchant_id:7}<tool_call|>",
                )
            val fake =
                FakeTextModel(script = { _, onToken ->
                    calls++
                    if (calls <= script.size) {
                        script[calls - 1]
                    } else {
                        onToken("done")
                        "done"
                    }
                })
            val e = engine(fake)
            val result = e.chat(ChatRequest("sys", emptyList(), "order sushi"), tools()) { true }
            assertEquals(ChatResult.Reply("done", halted = false), result)
            // 5 tool rounds + the final prose round; no round gated or placed an order.
            assertEquals(6, calls)
            e.close()
        }

    @Test fun shopScriptSearchesAddsAndHandsOff() =
        runBlocking {
            var calls = 0
            val quoted = { s: String -> "<|\"|>" + s + "<|\"|>" }
            val script =
                listOf(
                    "<|tool_call>call:search_products{query:${quoted("mug")}}<tool_call|>",
                    "<|tool_call>call:get_product_detail{shop_domain:${quoted(
                        "kitchen.example",
                    )},product_id:${quoted("p1")}}<tool_call|>",
                    "<|tool_call>call:shop_add_to_cart{shop_domain:${quoted(
                        "kitchen.example",
                    )},variant_id:${quoted("v1")},quantity:1}<tool_call|>",
                    "<|tool_call>call:shop_get_cart{}<tool_call|>",
                    "<|tool_call>call:start_shop_checkout{shop_domain:${quoted("kitchen.example")}}<tool_call|>",
                )
            val fake =
                FakeTextModel(script = { _, onToken ->
                    calls++
                    if (calls <= script.size) {
                        script[calls - 1]
                    } else {
                        onToken("done")
                        "done"
                    }
                })
            val e = engine(fake)
            val result = e.chat(ChatRequest("sys", emptyList(), "buy a mug"), tools()) { true }
            assertEquals(ChatResult.Reply("done", halted = false), result)
            assertEquals(6, calls)
            e.close()
        }

    @Test fun haltedStreamAndTooLongAndUnavailable() =
        runBlocking {
            val fake = FakeTextModel()
            val e = engine(fake)
            val halted = e.chat(ChatRequest("sys", emptyList(), "hi"), tools()) { false }
            assertTrue(halted is ChatResult.Reply && halted.halted)

            fake.positions = Int.MAX_VALUE
            val tooLong = e.chat(ChatRequest("sys", listOf(HistoryTurn(true, "q")), "hi"), tools()) { true }
            assertEquals(ChatResult.TooLong, tooLong)
            e.close()

            val unavailable = MamlChatEngine(File(ctx.cacheDir, "nope"))
            unavailable.textModelOpener = { null to "fake load error" }
            assertTrue(!unavailable.load())
            assertEquals("fake load error", unavailable.loadError())
            assertEquals(
                ChatResult.Unavailable,
                unavailable.chat(ChatRequest("s", emptyList(), "hi"), tools()) { true },
            )
            assertNull(unavailable.extract("s", "u", emptyList()) { true })
            unavailable.close()
        }

    @Test fun extractReturnsGeneratedText() =
        runBlocking {
            val fake =
                FakeTextModel(script = { _, onToken ->
                    onToken("{\"a\":1}")
                    "{\"a\":1}"
                })
            val e = engine(fake)
            assertEquals("{\"a\":1}", e.extract("sys", "extract this", emptyList()) { true })
            e.close()
        }

    @Test fun prefixIsSeededOncePerSystemPrompt() =
        runBlocking {
            val fake = FakeTextModel()
            val e = engine(fake)
            e.chat(ChatRequest("same system", emptyList(), "one"), tools()) { true }
            e.chat(ChatRequest("same system", emptyList(), "two"), tools()) { true }
            assertEquals(1, fake.prefixLoads)
            e.chat(ChatRequest("other system", emptyList(), "three"), tools()) { true }
            assertEquals(2, fake.prefixLoads)
            assertNotNull(fake.lastConversation)
            e.close()
        }

    @Test fun preparePrefixWarmsHeaderWhenNoBakedCacheExists() =
        runBlocking {
            val fake = FakeTextModel()
            fake.prefixOk = false
            val e = engine(fake)
            val toolSet = tools()
            e.preparePrefix("same system", toolSet.declarations)
            // One warm generation at the warm budget pre-fills the header; the
            // baked-prefix attempt happened exactly once, before it.
            assertEquals(1, fake.prefixLoads)
            assertEquals(1, fake.generateCalls)
            assertEquals(MamlChatEngine.WARM_REPLY_LIMIT, fake.lastLimit)
            assertEquals(MamlChatEngine.WARM_TURN_TEXT, fake.lastConversation.single().text)
            // The first real send reuses the prepared prefix: no second seed,
            // no second warm-up, and the reply streams as before.
            val result = e.chat(ChatRequest("same system", emptyList(), "hello"), toolSet) { true }
            assertEquals(ChatResult.Reply("plain answer", halted = false), result)
            assertEquals(1, fake.prefixLoads, "chat must not re-seed a prepared prefix")
            assertEquals(2, fake.generateCalls)
            e.close()
        }

    @Test fun preparePrefixSkipsWarmWhenBakedCacheLoads() =
        runBlocking {
            val fake = FakeTextModel()
            val e = engine(fake)
            e.preparePrefix("same system", tools().declarations)
            assertEquals(1, fake.prefixLoads)
            assertEquals(0, fake.generateCalls, "a loaded baked prefix needs no warm generation")
            e.close()
        }

    @Test fun seededPrefixKeepsSystemBeforeToolDeclarations() =
        runBlocking {
            val fake = FakeTextModel()
            val e = engine(fake)
            e.preparePrefix("SYS-PROMPT", tools().declarations)
            val prefix = fake.lastPrefix ?: error("no prefix seeded")
            assertTrue(prefix.startsWith("<bos><|turn>system\nSYS-PROMPT"), prefix.take(60))
            // Tool declarations follow the system text, inside the system turn:
            // the stable header ordering any KV prefix reuse depends on.
            assertTrue(prefix.indexOf("SYS-PROMPT") < prefix.indexOf("declaration:"), prefix.take(120))
            assertTrue(prefix.endsWith("<turn|>\n"), prefix.takeLast(20))
            e.close()
        }

    @Test fun chatRecordsTtftTimingMarks() =
        runBlocking {
            val fake = FakeTextModel()
            val e = engine(fake)
            e.chat(ChatRequest("sys", emptyList(), "hello"), tools()) { true }
            val timing = e.lastTiming ?: error("no timing recorded")
            assertTrue(timing.ttftMillis() != null, timing.summary())
            assertTrue(timing.prefillMillis() != null, timing.summary())
            e.close()
        }

    @Test fun mediaTurnsDegradeWithoutTowers() =
        runBlocking {
            // Real PNG on disk; the vision tower cannot load on the JVM, so the
            // turn must reach the model text-only rather than failing.
            val image = java.awt.image.BufferedImage(6, 6, java.awt.image.BufferedImage.TYPE_INT_ARGB)
            val png = File(ctx.cacheDir, "chat.png")
            javax.imageio.ImageIO.write(image, "png", png)
            val fake = FakeTextModel()
            val e = engine(fake)
            val result =
                e.chat(
                    ChatRequest("sys", emptyList(), "look at this", imagePaths = listOf(png.absolutePath)),
                    tools(),
                ) { true }
            assertEquals(ChatResult.Reply("plain answer", halted = false), result)
            assertTrue(
                fake.lastConversation
                    .last()
                    .images
                    .isEmpty(),
            )

            // Valid WAV: decoded, then dropped because the audio tower is absent.
            val wav = File(ctx.cacheDir, "clip.wav")
            val samples = ShortArray(1600)
            val header =
                java.nio.ByteBuffer
                    .allocate(44)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray())
            header.putInt(36 + samples.size * 2)
            header.put("WAVE".toByteArray())
            header.put("fmt ".toByteArray())
            header.putInt(16)
            header.putShort(1.toShort())
            header.putShort(1.toShort())
            header.putInt(16000)
            header.putInt(32000)
            header.putShort(2.toShort())
            header.putShort(16.toShort())
            header.put("data".toByteArray())
            header.putInt(samples.size * 2)
            val pcm =
                java.nio.ByteBuffer
                    .allocate(samples.size * 2)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (s in samples) pcm.putShort(s)
            wav.writeBytes(header.array() + pcm.array())
            val result2 =
                e.chat(
                    ChatRequest("sys", emptyList(), "listen", audioPath = wav.absolutePath),
                    tools(),
                ) { true }
            assertEquals(ChatResult.Reply("plain answer", halted = false), result2)
            assertTrue(
                fake.lastConversation
                    .last()
                    .audio
                    .isEmpty(),
            )

            // Non-WAV audio and a missing file are dropped the same way.
            val notWav = File(ctx.cacheDir, "note.txt").apply { writeText("hello") }
            assertEquals(
                ChatResult.Reply("plain answer", halted = false),
                e.chat(ChatRequest("sys", emptyList(), "listen", audioPath = notWav.absolutePath), tools()) { true },
            )
            assertEquals(
                ChatResult.Reply("plain answer", halted = false),
                e.chat(
                    ChatRequest("sys", emptyList(), "listen", audioPath = File(ctx.cacheDir, "gone.wav").absolutePath),
                    tools(),
                ) {
                    true
                },
            )
            e.close()
        }

    // #929: an attached photo must reach the model as a vision input on its
    // turn, with its text — on the first message and on later ones alike.
    // The tower cannot load on the JVM, so the fake encoder stands in for it
    // and the fake text model captures the exact turns it was handed.
    private fun visionEngine(fake: FakeTextModel): MamlChatEngine {
        val e = engine(fake)
        e.imageEncoder = { path -> FloatArray(1536) { i -> if (i == 0) path.length.toFloat() else 0f } }
        return e
    }

    @Test fun firstMessagePhotoReachesModelAsVisionInput() =
        runBlocking {
            val fake = FakeTextModel()
            val e = visionEngine(fake)
            val result =
                e.chat(
                    ChatRequest("sys", emptyList(), "what is in this photo?", imagePaths = listOf("/photos/first.jpg")),
                    tools(),
                ) { true }
            assertEquals(ChatResult.Reply("plain answer", halted = false), result)
            val turn = fake.lastConversation.single()
            assertTrue(turn.text.endsWith("what is in this photo?"), turn.text)
            assertEquals(1, turn.images.size, "first-message photo must be a vision input, got ${turn.images.size}")
            assertEquals(1536, turn.images.single().size)
            e.close()
        }

    @Test fun historyPhotoReachesModelAsVisionInputOnLaterTurns() =
        runBlocking {
            val fake = FakeTextModel()
            val e = visionEngine(fake)
            val history =
                listOf(
                    HistoryTurn(true, "what is in this photo?", imagePaths = listOf("/photos/first.jpg")),
                    HistoryTurn(false, "a dog"),
                )
            val result = e.chat(ChatRequest("sys", history, "what colour is it?"), tools()) { true }
            assertEquals(ChatResult.Reply("plain answer", halted = false), result)
            val photoTurn = fake.lastConversation.first()
            assertTrue(photoTurn.text.endsWith("what is in this photo?"), photoTurn.text)
            assertEquals(
                1,
                photoTurn.images.size,
                "history photo must stay a vision input, got ${photoTurn.images.size}",
            )
            // The follow-up turn itself is text-only, as sent.
            assertTrue(
                fake.lastConversation
                    .last()
                    .images
                    .isEmpty(),
            )
            e.close()
        }

    // #929: on device the tower encode at the reference budget can fail
    // (its scratch cost is quadratic in the budget) where a smaller accepted
    // budget succeeds. Production had a single attempt, and the null dropped
    // the photo without a word — the turn reached the model text-only and it
    // asked the user to send a picture they had already sent. The fake tower
    // here fails the default budget the way the real one can, so this test
    // only passes if the engine walks the budgets down.
    @Test fun photoFallsBackToSmallerBudgetWhenDefaultEncodeFails() =
        runBlocking {
            val image = java.awt.image.BufferedImage(8, 6, java.awt.image.BufferedImage.TYPE_INT_ARGB)
            val png = File(ctx.cacheDir, "fallback-photo.png")
            javax.imageio.ImageIO.write(image, "png", png)
            val fake = FakeTextModel()
            val e = engine(fake)
            val attempted = mutableListOf<Int>()
            e.towerEncoder = { _, budget ->
                attempted += budget
                if (budget == Gemma4VisionHandle.SOFT_TOKENS_DEFAULT) null else FloatArray(1536)
            }
            val result =
                e.chat(
                    ChatRequest("sys", emptyList(), "what is in this photo?", imagePaths = listOf(png.absolutePath)),
                    tools(),
                ) { true }
            assertEquals(ChatResult.Reply("plain answer", halted = false), result)
            assertEquals(
                listOf(Gemma4VisionHandle.SOFT_TOKENS_DEFAULT, 140),
                attempted,
                "encode must retry at the next smaller budget, got $attempted",
            )
            val turn = fake.lastConversation.single()
            assertEquals(1, turn.images.size, "photo must reach the model as a vision input, got ${turn.images.size}")
            // The fallback result is cached like any encode: a later turn over
            // the same photo does not encode again.
            val again =
                e.chat(
                    ChatRequest("sys", emptyList(), "and now?", imagePaths = listOf(png.absolutePath)),
                    tools(),
                ) { true }
            assertEquals(ChatResult.Reply("plain answer", halted = false), again)
            assertEquals(2, attempted.size, "cached photo must not re-encode, got $attempted")
            e.close()
        }

    @Test fun photoThatFailsEveryBudgetStillAnswersTextOnly() =
        runBlocking {
            val image = java.awt.image.BufferedImage(8, 6, java.awt.image.BufferedImage.TYPE_INT_ARGB)
            val png = File(ctx.cacheDir, "unencodable-photo.png")
            javax.imageio.ImageIO.write(image, "png", png)
            val fake = FakeTextModel()
            val e = engine(fake)
            val attempted = mutableListOf<Int>()
            e.towerEncoder = { _, budget ->
                attempted += budget
                null
            }
            val result =
                e.chat(
                    ChatRequest("sys", emptyList(), "what is in this photo?", imagePaths = listOf(png.absolutePath)),
                    tools(),
                ) { true }
            assertEquals(ChatResult.Reply("plain answer", halted = false), result)
            assertEquals(MamlChatEngine.IMAGE_ENCODE_BUDGETS, attempted, "every budget must be tried before dropping")
            assertTrue(
                fake.lastConversation
                    .single()
                    .images
                    .isEmpty(),
            )
            e.close()
        }

    @Test fun historyIsTrimmedWhenItCannotFit() =
        runBlocking {
            val fake = FakeTextModel()
            fake.script = { _, onToken ->
                onToken("ok")
                "ok"
            }
            // Positions grow with conversation length, so only a prefix fits.
            val e = MamlChatEngine(File(ctx.cacheDir, "fake-model"))
            val sizing =
                object : MamlChatEngine.TextModel by fake {
                    override fun positionsFor(
                        conversation: List<Gemma4Handle.Turn>,
                        system: String?,
                        tools: List<Gemma4Handle.ToolDeclaration>,
                        limit: Int,
                    ): Int = conversation.size * 2000
                }
            e.textModelOpener = { sizing to null }
            val history = (1..20).map { HistoryTurn(it % 2 == 0, "turn $it") }
            val result = e.chat(ChatRequest("sys", history, "now"), tools()) { true }
            assertEquals(ChatResult.Reply("ok", halted = false), result)
            assertTrue(
                fake.lastConversation.size < history.size + 1,
                "expected trimming, got ${fake.lastConversation.size} of ${history.size + 1}",
            )
            e.close()
        }

    @Test fun blankToolLoopTurnRecoversViaPlainTextFallbackAndReseedsPrefix() =
        runBlocking {
            val observedToolCounts = mutableListOf<Int>()
            val fake = FakeTextModel()
            var call = 0
            val recording =
                object : MamlChatEngine.TextModel by fake {
                    override fun generate(
                        conversation: List<Gemma4Handle.Turn>,
                        system: String?,
                        tools: List<Gemma4Handle.ToolDeclaration>,
                        limit: Int,
                        continuation: String,
                        sampling: Sampling,
                        onToken: (String) -> Boolean,
                    ): String? {
                        observedToolCounts += tools.size
                        call++
                        return if (call == 1) {
                            // Unclosed tool call with no prose leaves visible text blank.
                            "<|tool_call>call:get_memories{"
                        } else {
                            onToken("I can help with notes, calendar, and more.")
                            "I can help with notes, calendar, and more."
                        }
                    }
                }
            val e = MamlChatEngine(File(ctx.cacheDir, "fake-model"))
            e.textModelOpener = { recording to null }
            val result = e.chat(ChatRequest("sys", emptyList(), "What are your capabilities?"), tools()) { true }
            assertEquals(ChatResult.Reply("I can help with notes, calendar, and more.", halted = false), result)
            assertEquals(2, observedToolCounts.size)
            assertTrue(observedToolCounts[0] > 0, "first round runs with tool declarations")
            assertEquals(0, observedToolCounts[1], "blank-reply fallback runs without tools")
            // Next turn must re-seed the baked prefix because the no-tools fallback replaced the KV cache.
            val beforeLoads = fake.prefixLoads
            e.chat(ChatRequest("sys", emptyList(), "second question"), tools()) { true }
            assertEquals(beforeLoads + 1, fake.prefixLoads, "next turn must re-seed prefix after no-tools fallback")
            e.close()
        }

    @Test fun blankFallbackNativeFailureSurfacesUnavailable() =
        runBlocking {
            var call = 0
            val fake =
                FakeTextModel(script = { _, _ ->
                    call++
                    if (call == 1) "" else null
                })
            val e = engine(fake)
            val result = e.chat(ChatRequest("sys", emptyList(), "What are your capabilities?"), tools()) { true }
            assertEquals(ChatResult.Unavailable, result)
            assertEquals(2, call)
            e.close()
        }

    @Test fun nonFiniteFailureDisablesIntDotBypassesPrefixAndRecovers() =
        runBlocking {
            val fake = FakeTextModel()
            var call = 0
            var dotDisabled = 0
            var resets = 0
            val recording =
                object : MamlChatEngine.TextModel by fake {
                    override fun generate(
                        conversation: List<Gemma4Handle.Turn>,
                        system: String?,
                        tools: List<Gemma4Handle.ToolDeclaration>,
                        limit: Int,
                        continuation: String,
                        sampling: Sampling,
                        onToken: (String) -> Boolean,
                    ): String? {
                        call++
                        return if (call == 1) null else "Recovered cleanly."
                    }

                    override fun lastDecodeDiagnostics() =
                        com.vayunmathur.library.ml.DecodeDiagnostics(
                            generatedTokens = 0,
                            firstTokenId = -1,
                            stopTokenId = -1,
                            nonFiniteLogits = call == 1,
                            gpuName = "Adreno 710",
                            intDot = dotDisabled == 0,
                            bakedPrefix = call == 1,
                            stopReason = "native_error",
                        )

                    override fun disableIntDot(): Boolean {
                        dotDisabled++
                        return true
                    }

                    override fun reset() {
                        resets++
                    }
                }
            val e = MamlChatEngine(File(ctx.cacheDir, "fake-model"))
            e.textModelOpener = { recording to null }
            val result = e.chat(ChatRequest("sys", emptyList(), "hi"), tools()) { true }
            assertEquals(ChatResult.Reply("Recovered cleanly.", halted = false), result)
            assertEquals(1, dotDisabled)
            assertEquals(1, resets)
            val prefixLoadsBefore = fake.prefixLoads
            e.chat(ChatRequest("sys", emptyList(), "next"), tools()) { true }
            assertEquals(prefixLoadsBefore, fake.prefixLoads, "baked prefix stays bypassed after NaN recovery")
            e.close()
        }

    @Test fun unrecoverableBlankReplyCarriesCompactDiagnostics() =
        runBlocking {
            val fake = FakeTextModel(script = { _, _ -> "" })
            val recording =
                object : MamlChatEngine.TextModel by fake {
                    override fun lastDecodeDiagnostics() =
                        com.vayunmathur.library.ml.DecodeDiagnostics(
                            generatedTokens = 1,
                            firstTokenId = 107,
                            stopTokenId = 106,
                            nonFiniteLogits = false,
                            gpuName = "Adreno 710",
                            intDot = false,
                            bakedPrefix = false,
                            stopReason = "stop",
                        )
                }
            val e = MamlChatEngine(File(ctx.cacheDir, "fake-model"))
            e.textModelOpener = { recording to null }
            val result = e.chat(ChatRequest("sys", emptyList(), "hi"), tools()) { true }
            val reply = result as ChatResult.Reply
            assertEquals("", reply.text)
            assertTrue(reply.diagnostic!!.contains("tokens=1"))
            assertTrue(reply.diagnostic!!.contains("gpu=Adreno 710"))
            assertTrue(reply.diagnostic!!.contains("stop=106"))
            e.close()
        }

    @Test fun degenerateUnusedOutputTriggersCleanRecoveryWithoutPrefixOrIntDot() =
        runBlocking {
            val fake = FakeTextModel()
            var call = 0
            var dotDisabled = 0
            var resets = 0
            val recording =
                object : MamlChatEngine.TextModel by fake {
                    override fun generate(
                        conversation: List<Gemma4Handle.Turn>,
                        system: String?,
                        tools: List<Gemma4Handle.ToolDeclaration>,
                        limit: Int,
                        continuation: String,
                        sampling: Sampling,
                        onToken: (String) -> Boolean,
                    ): String? {
                        call++
                        return if (call == 1) {
                            "<unused12><unused4><unused39><unused7>"
                        } else {
                            onToken("Clean answer after recovery.")
                            "Clean answer after recovery."
                        }
                    }

                    override fun disableIntDot(): Boolean {
                        dotDisabled++
                        return true
                    }

                    override fun reset() {
                        resets++
                    }
                }
            val e = MamlChatEngine(File(ctx.cacheDir, "fake-model"))
            e.textModelOpener = { recording to null }
            val result = e.chat(ChatRequest("sys", emptyList(), "hello"), tools()) { true }
            assertEquals(ChatResult.Reply("Clean answer after recovery.", halted = false), result)
            assertEquals(2, call)
            assertEquals(1, dotDisabled)
            assertEquals(1, resets)
            val loadsBeforeNext = fake.prefixLoads
            e.chat(ChatRequest("sys", emptyList(), "next"), tools()) { true }
            assertEquals(loadsBeforeNext, fake.prefixLoads, "baked prefix stays bypassed after degenerate recovery")
            e.close()
        }

    @Test fun closeAndAwaitWaitsForNativeHandleCloseOnEngineThread() =
        runBlocking {
            val fake = FakeTextModel()
            val closeFinished =
                java.util.concurrent.atomic
                    .AtomicBoolean(false)
            val slowClose =
                object : MamlChatEngine.TextModel by fake {
                    override fun close() {
                        Thread.sleep(80)
                        closeFinished.set(true)
                        fake.close()
                    }
                }
            val e = MamlChatEngine(File(ctx.cacheDir, "fake-model"))
            e.textModelOpener = { slowClose to null }
            assertTrue(e.load())
            e.closeAndAwait()
            assertTrue(closeFinished.get(), "closeAndAwait must wait until handle.close() finishes on maml-engine")
        }

    @Test fun chatInjectsRuntimeDateContextOnceAndLeavesExtractUntouched() =
        runBlocking {
            val fake = FakeTextModel()
            val e = engine(fake)
            e.todayProvider = { java.time.LocalDate.of(2026, 12, 28) }
            e.chat(ChatRequest("sys", emptyList(), "What is the price of Bitcoin today?"), tools()) { true }
            val firstTurnText = fake.lastConversation.single().text
            assertTrue(firstTurnText.startsWith("[Date: 2026-12-28. "), firstTurnText)
            assertTrue(firstTurnText.endsWith("What is the price of Bitcoin today?"), firstTurnText)

            // Multi-turn: only the first user turn receives the runtime context prefix.
            e.chat(
                ChatRequest("sys", listOf(HistoryTurn(true, "first q"), HistoryTurn(false, "first a")), "second q"),
                tools(),
            ) { true }
            assertTrue(
                fake.lastConversation
                    .first()
                    .text
                    .startsWith("[Date: 2026-12-28. "),
            )
            assertEquals("second q", fake.lastConversation.last().text)

            // extract() has no tools and must stay completely untouched.
            e.extract("sys", "raw extraction input", emptyList()) { true }
            assertEquals("raw extraction input", fake.lastConversation.single().text)
            e.close()
        }

    @Test fun chatNormalizesAliasedWebReadAndRecoversGarbledPromptUrl() =
        runBlocking {
            var calls = 0
            val fetchedUrls = mutableListOf<String>()
            val fakeWeb =
                com.vayunmathur.openassistant.network.AssistantWebTools(
                    readTransport = { proxyUrl ->
                        val target = java.net.URLDecoder.decode(proxyUrl.substringAfter("url="), "UTF-8")
                        fetchedUrls += target
                        com.vayunmathur.openassistant.network.ReadProxyResponse(
                            body =
                                """{"url":"$target","title":"2026 FIFA World Cup",""" +
                                    """"text":"Tournament summary.","truncated":false}""",
                        )
                    },
                    nowMillis = { 1_000L },
                )
            val fake =
                FakeTextModel(script = { continuation, onToken ->
                    calls++
                    if (calls == 1) {
                        "<|tool_call>call:web_read_article{url: " +
                            "\"https://en.wiki.wiki/wiki/2026_FIFA_World_Cup\"}<tool_call|>"
                    } else {
                        assertTrue(continuation.contains("Tournament summary."), continuation)
                        onToken("Summary ready")
                        "Summary ready"
                    }
                })
            val e = engine(fake)
            val toolSet = AssistantTools(ctx, InferenceServiceFakeEngineTest.FakeMemoryDao(), webTools = fakeWeb)
            val result =
                e.chat(
                    ChatRequest("sys", emptyList(), "Summarize https://en.wikipedia.org/wiki/2026_FIFA_World_Cup"),
                    toolSet,
                ) { true }
            assertEquals(ChatResult.Reply("Summary ready", halted = false), result)
            assertEquals(listOf("https://en.wikipedia.org/wiki/2026_FIFA_World_Cup"), fetchedUrls)
            e.close()
        }

    @Test fun blankRoundOneAfterExecutedToolFormatsToolResultAndSkipsToollessFallback() =
        runBlocking {
            val observedToolCounts = mutableListOf<Int>()
            val streamed = mutableListOf<String>()
            val fake = FakeTextModel()
            var call = 0
            val recording =
                object : MamlChatEngine.TextModel by fake {
                    override fun generate(
                        conversation: List<Gemma4Handle.Turn>,
                        system: String?,
                        tools: List<Gemma4Handle.ToolDeclaration>,
                        limit: Int,
                        continuation: String,
                        sampling: Sampling,
                        onToken: (String) -> Boolean,
                    ): String? {
                        observedToolCounts += tools.size
                        call++
                        return if (call == 1) {
                            "<|tool_call>call:add_to_memory{content:<|\"|>Groceries: milk<|\"|>}<tool_call|>"
                        } else {
                            // Model immediately ends Round 1 with blank text after tool succeeded.
                            ""
                        }
                    }
                }
            val e = MamlChatEngine(File(ctx.cacheDir, "fake-model"))
            e.textModelOpener = { recording to null }
            val result =
                e.chat(ChatRequest("sys", emptyList(), "Remember groceries: milk"), tools()) { text ->
                    streamed += text
                    true
                }
            assertEquals(ChatResult.Reply("Added memory.", halted = false), result)
            assertEquals(2, observedToolCounts.size, "must not invoke tool-less recoverBlankReply()")
            assertTrue(observedToolCounts.all { it > 0 }, "no tool-less regeneration should run: $observedToolCounts")
            assertEquals("Added memory.", streamed.last())
            e.close()
        }

    @Test fun blankRoundOneAfterMissingLauncherReturnsGracefulMessageWithoutToollessFallback() =
        runBlocking {
            val savedLauncher = com.vayunmathur.openassistant.MainActivity.intentLauncherOrNull
            com.vayunmathur.openassistant.MainActivity.intentLauncher = null
            try {
                val observedToolCounts = mutableListOf<Int>()
                val fake = FakeTextModel()
                var call = 0
                val recording =
                    object : MamlChatEngine.TextModel by fake {
                        override fun generate(
                            conversation: List<Gemma4Handle.Turn>,
                            system: String?,
                            tools: List<Gemma4Handle.ToolDeclaration>,
                            limit: Int,
                            continuation: String,
                            sampling: Sampling,
                            onToken: (String) -> Boolean,
                        ): String? {
                            observedToolCounts += tools.size
                            call++
                            return if (call == 1) {
                                "<|tool_call>call:get_notes{}<tool_call|>"
                            } else {
                                ""
                            }
                        }
                    }
                val e = MamlChatEngine(File(ctx.cacheDir, "fake-model"))
                e.textModelOpener = { recording to null }
                val result = e.chat(ChatRequest("sys", emptyList(), "Show my notes"), tools()) { true }
                assertEquals(
                    ChatResult.Reply("Please open OpenAssistant on your phone to access Notes.", halted = false),
                    result,
                )
                assertEquals(2, observedToolCounts.size)
                assertTrue(observedToolCounts.all { it > 0 })
                e.close()
            } finally {
                com.vayunmathur.openassistant.MainActivity.intentLauncher = savedLauncher
            }
        }

    @Test fun webSearchResolvesModelAuthoredSourceCitationsEndToEnd() =
        runBlocking {
            AssistantWebTools.clearSharedForTest()
            val exactUrl = "https://en.wikipedia.org/wiki/History%20of%20the%20World%20Wide%20Web"
            val webTools =
                AssistantWebTools(
                    transport = {
                        """{"type":"text","query":"www","text":[""" +
                            """{"title":"History of the World Wide Web","url":"$exactUrl",""" +
                            """"snippet":"Tim Berners-Lee invented the World Wide Web in 1989."}]}"""
                    },
                    nowMillis = { 10_000L },
                )
            val toolSet = AssistantTools(ctx, InferenceServiceFakeEngineTest.FakeMemoryDao(), webTools = webTools)
            var calls = 0
            val fake =
                FakeTextModel(script = { _, onToken ->
                    calls++
                    if (calls == 1) {
                        "<|tool_call>call:web_search{query:<|\"|>who invented WWW<|\"|>," +
                            "kind:<|\"|>text<|\"|>}<tool_call|>"
                    } else {
                        val reply =
                            "Tim Berners-Lee invented it in 1989 [[1]](source:1), " +
                                "plain [1], bad [[9]](source:9)."
                        onToken(reply)
                        reply
                    }
                })
            val e = engine(fake)
            val streamed = mutableListOf<String>()
            val result =
                e.chat(ChatRequest("sys", emptyList(), "Who invented the Web?"), toolSet) { visible ->
                    streamed += visible
                    true
                }
            val expected = "Tim Berners-Lee invented it in 1989 [[1]]($exactUrl), plain [1], bad [9]."
            assertEquals(ChatResult.Reply(expected, halted = false), result)
            assertEquals(expected, streamed.last())
            e.close()
        }

    @Test fun missingNotesAppSkipsConfirmationCardAndReportsFriendlyMessage() =
        runBlocking {
            var calls = 0
            val quoted = { s: String -> "<|\"|>" + s + "<|\"|>" }
            var observedContinuation = ""
            val fake =
                FakeTextModel(script = { continuation, onToken ->
                    calls++
                    if (calls == 1) {
                        "<|tool_call>call:create_note{title:${quoted("User Profile Info")}," +
                            "content:${quoted("User's name is UpFour")}}<tool_call|>"
                    } else {
                        observedContinuation = continuation
                        onToken("Notes is not installed.")
                        "Notes is not installed."
                    }
                })
            val e = engine(fake)
            val result = e.chat(ChatRequest("sys", emptyList(), "Remember my name"), tools()) { true }
            assertEquals(ChatResult.Reply("Notes is not installed.", halted = false), result)
            assertEquals(2, calls, "must return missing-app tool response instead of pausing on Confirm card")
            assertTrue(
                observedContinuation.contains("The Notes app is required but not installed."),
                observedContinuation,
            )
            assertTrue(!observedContinuation.contains("ActivityNotFoundException"), observedContinuation)
            e.close()
        }

    @Test fun outdatedNotesAppSkipsConfirmationCardAndReportsUpdateNeeded() =
        runBlocking {
            org.robolectric.Shadows.shadowOf(ctx.packageManager).installPackage(
                android.content.pm
                    .PackageInfo()
                    .apply { packageName = "com.vayunmathur.notes" },
            )
            var calls = 0
            val quoted = { s: String -> "<|\"|>" + s + "<|\"|>" }
            var observedContinuation = ""
            val fake =
                FakeTextModel(script = { continuation, _ ->
                    calls++
                    if (calls == 1) {
                        "<|tool_call>call:create_note{title:${quoted("Profile")}," +
                            "content:${quoted("Body")}}<tool_call|>"
                    } else {
                        observedContinuation = continuation
                        ""
                    }
                })
            val e = engine(fake)
            val result = e.chat(ChatRequest("sys", emptyList(), "Save a note"), tools()) { true }
            assertTrue(result is ChatResult.Reply, "$result")
            val replyText = (result as ChatResult.Reply).text
            assertTrue(replyText.contains("The Notes app is installed but needs an update"), replyText)
            assertTrue(!replyText.contains("Try to help the user"), replyText)
            assertTrue(
                observedContinuation.contains("The Notes app is installed but needs an update"),
                observedContinuation,
            )
            e.close()
        }
}
