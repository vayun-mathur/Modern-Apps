package com.vayunmathur.openassistant.platform

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.ml.Gemma4Handle
import com.vayunmathur.library.ml.Sampling
import com.vayunmathur.openassistant.network.AssistantWebTools
import com.vayunmathur.openassistant.util.InferenceServiceFakeEngineTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The engine lock covers model calls only: a turn parked in a web tool must
 * not stop another conversation from generating, and a kept photo is encoded
 * once, not once per turn.
 */
@RunWith(RobolectricTestRunner::class)
class MamlConcurrencyTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private class FakeModel(
        val script: (List<Gemma4Handle.Turn>, String, (String) -> Boolean) -> String?,
    ) : MamlChatEngine.TextModel {
        override val available = true

        override fun loadPrefix(prefix: String) = true

        override fun positionsFor(
            conversation: List<Gemma4Handle.Turn>,
            system: String?,
            tools: List<Gemma4Handle.ToolDeclaration>,
            limit: Int,
        ) = 10

        override fun generate(
            conversation: List<Gemma4Handle.Turn>,
            system: String?,
            tools: List<Gemma4Handle.ToolDeclaration>,
            limit: Int,
            continuation: String,
            sampling: Sampling,
            onToken: (String) -> Boolean,
        ): String? = script(conversation, continuation, onToken)

        override fun close() {}
    }

    private fun engine(model: MamlChatEngine.TextModel): MamlChatEngine {
        val e = MamlChatEngine(File(ctx.cacheDir, "fake-model"))
        e.textModelOpener = { model to null }
        return e
    }

    @Test fun toolWaitDoesNotBlockAnotherConversation() =
        runBlocking<Unit> {
            val gate = CompletableDeferred<String>()
            var slowRounds = 0
            val model =
                FakeModel { conversation, _, onToken ->
                    val last = conversation.lastOrNull()?.text.orEmpty()
                    when {
                        last.contains("slow") && slowRounds++ == 0 ->
                            "<|tool_call>call:web_search{query:<|\"|>news<|\"|>}<tool_call|>"
                        last.contains("slow") -> {
                            onToken("slow done")
                            "slow done"
                        }
                        else -> {
                            onToken("fast done")
                            "fast done"
                        }
                    }
                }
            val e = engine(model)
            val webTools =
                AssistantWebTools(
                    transport = { gate.await() },
                    readTransport = { error("unused") },
                    nowMillis = { 1_000L },
                )
            val tools = AssistantTools(ctx, InferenceServiceFakeEngineTest.FakeMemoryDao(), webTools = webTools)
            val slow = async { e.chat(ChatRequest("sys", emptyList(), "slow please"), tools) { true } }
            // The fast conversation completes while the slow one is parked in web_search.
            val fast =
                withTimeout(10_000) {
                    e.chat(ChatRequest("sys", emptyList(), "fast please"), tools) { true }
                }
            assertEquals(ChatResult.Reply("fast done", halted = false), fast)
            gate.complete("""{"type":"text","query":"news","text":[]}""")
            val slowResult = withTimeout(10_000) { slow.await() }
            assertTrue(slowResult is ChatResult.Reply && slowResult.text.contains("slow done"), "$slowResult")
            e.close()
        }

    @Test fun keptPhotoIsEncodedOnceAcrossTurns() =
        runBlocking<Unit> {
            val encodes = AtomicInteger(0)
            val model =
                FakeModel { _, _, onToken ->
                    onToken("ok")
                    "ok"
                }
            val e = engine(model)
            e.imageEncoder = {
                encodes.incrementAndGet()
                FloatArray(8)
            }
            val tools = AssistantTools(ctx, InferenceServiceFakeEngineTest.FakeMemoryDao())
            val history = listOf(HistoryTurn(true, "look at this", listOf("/tmp/photo-a.png")))
            repeat(3) {
                val result = e.chat(ChatRequest("sys", history, "and now?"), tools) { true }
                assertTrue(result is ChatResult.Reply, "$result")
            }
            assertEquals(1, encodes.get(), "same unchanged photo must be encoded once, then cached")
            assertTrue(e.cachedImageCount() <= MamlChatEngine.MAX_CACHED_IMAGES)
            e.close()
        }

    @Test fun closeIsIdempotentAndPostCloseCallsDegradeCleanly() =
        runBlocking<Unit> {
            val model =
                FakeModel { _, _, onToken ->
                    onToken("ok")
                    "ok"
                }
            val e = engine(model)
            assertTrue(e.load())
            // Double close must never throw RejectedExecutionException.
            e.close()
            e.close()
            assertEquals(false, e.load())
            assertEquals(
                ChatResult.Unavailable,
                e.chat(
                    ChatRequest("sys", emptyList(), "after close"),
                    AssistantTools(ctx, InferenceServiceFakeEngineTest.FakeMemoryDao()),
                ) {
                    true
                },
            )
            assertEquals(null, e.extract("sys", "after close", emptyList()) { true })
        }
}
