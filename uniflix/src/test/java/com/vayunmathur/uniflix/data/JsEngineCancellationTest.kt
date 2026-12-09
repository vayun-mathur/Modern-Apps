package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.MediaType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

private fun hardeningManifest(source: String) = JsPluginManifest.parse(
    "// @uniflix-plugin id=test.hardening name=\"Hardening\" version=1.0.0\n$source",
)

private val instantBridge = object : NetworkBridge {
    override suspend fun fetch(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: ByteArray?,
    ): FetchResult = FetchResult(status = 200, bytes = "{}".toByteArray())
}

/** E8: load + invoke share one deadline. */
class JsEngineSharedDeadlineTest {

    @Test
    fun load_plus_invoke_share_one_budget() {
        runBlocking {
            // Load burns ~300ms and resolve burns ~300ms: each fits a fresh
            // 500ms per-evaluate budget, together they exceed one shared one.
            val engine = JsPluginEngine(
                hardeningManifest(
                    "var s0 = Date.now(); while (Date.now() - s0 < 300) {}" +
                        "function resolve(a){ var s = Date.now(); while (Date.now() - s < 300) {} return '{}'; }",
                ),
                instantBridge,
                timeoutMs = 500,
            )
            val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
            assertTrue(failure.message!!.contains("imed out"), failure.message)
        }
    }
}

/** E7: WASM parse deadline discipline. */
class JsEngineWasmDeadlineTest {

    // Minimal valid WASM module: magic + version, no sections.
    private val emptyModule = byteArrayOf(0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00)

    @Test
    fun wasm_add_past_deadline_is_rejected_before_parse() {
        val table = WasmTable(deadlineNanos = System.nanoTime() - 1)
        val failure = assertFailsWith<IllegalStateException> { table.add(emptyModule) }
        assertTrue(failure.message!!.contains("timed out"), failure.message)
    }

    @Test
    fun wasm_add_within_deadline_instantiates() {
        val table = WasmTable(deadlineNanos = System.nanoTime() + 60_000_000_000L)
        assertEquals(1, table.add(emptyModule))
    }
}

/** E6: CDM session leak on malformed key response. */
class JsEngineCdmLeakTest {

    @Test
    fun malformed_key_response_closes_the_session_it_opened() {
        runBlocking {
            val closed = mutableListOf<String>()
            val fakeCrypto = object : WidevineCrypto {
                override fun provideKeyResponse(sessionId: ByteArray, keyResponse: ByteArray) = Unit
                override fun encrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, plain: ByteArray) = plain
                override fun decrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, cipher: ByteArray) = cipher
                override fun sign(sessionId: ByteArray, keyId: ByteArray, data: ByteArray) = data
                override fun verify(sessionId: ByteArray, keyId: ByteArray, data: ByteArray, signature: ByteArray) = true
                override fun closeSession(sessionId: ByteArray) { closed += sessionId.decodeToString() }
            }
            val sid = java.util.Base64.getEncoder().encodeToString("orphan-1".toByteArray())
            val engine = JsPluginEngine(
                hardeningManifest("function resolve(a){ __udrm_widevine_keyrequest(); return '{}'; }"),
                instantBridge,
                // Missing required fields: the strict parse fails, but the
                // sessionId is still extractable for cleanup.
                widevineKeyRequest = { """{"sessionId":"$sid"}""" },
                widevineCrypto = fakeCrypto,
            )
            val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
            assertTrue(failure.message!!.contains("malformed"), failure.message)
            assertEquals(listOf("orphan-1"), closed)
        }
    }
}

/** E5: dedicated JS dispatcher. */
class JsEngineDispatcherTest {

    @Test
    fun js_evaluation_does_not_run_on_dispatchers_default() {
        assertTrue(
            JsEngineDispatcher !== kotlinx.coroutines.Dispatchers.Default,
            "JS evaluation must not share Dispatchers.Default",
        )
    }

    @Test
    fun concurrent_engine_calls_all_complete() {
        runBlocking {
            val engines = (1..6).map {
                JsPluginEngine(
                    hardeningManifest("function resolve(a){ return '{}'; }"),
                    instantBridge,
                )
            }
            val results = engines.map { async { it.resolve("{}") } }.map { it.await() }
            assertEquals(List(6) { "{}" }, results)
        }
    }
}

/** E4: early response cap. */
class JsEngineResponseCapTest {

    @Test
    fun declared_oversize_content_length_fails_before_body_use() {
        runBlocking {
            val bridge = object : NetworkBridge {
                override suspend fun fetch(
                    url: String,
                    method: String,
                    headers: Map<String, String>,
                    body: ByteArray?,
                ): FetchResult = FetchResult(
                    status = 200,
                    bytes = "{}".toByteArray(),
                    headers = mapOf("Content-Length" to listOf("${9 * 1024 * 1024}")),
                )
            }
            val engine = JsPluginEngine(
                hardeningManifest(
                    "function resolve(a){ __ufetch('https://x.example/', 'GET', '{}', null); return '{}'; }",
                ),
                bridge,
            )
            val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
            assertTrue(failure.message!!.contains("too large"), failure.message)
        }
    }
}

/** E3: QuickJS heap/stack caps. */
class JsEngineMemoryLimitTest {

    @Test
    fun allocation_past_memory_limit_fails_as_plugin_error_not_oom() {
        runBlocking {
            val engine = JsPluginEngine(
                hardeningManifest(
                    "function resolve(a){ var s=''; for (var i=0;i<64;i++) s += 'x'.repeat(1024*1024); return '{}'; }",
                ),
                instantBridge,
                memoryLimitBytes = 8L * 1024 * 1024,
            )
            val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
            assertTrue(failure.message!!.contains("'Hardening'"), failure.message)
        }
    }

    @Test
    fun deep_recursion_hits_stack_limit_as_plugin_error() {
        runBlocking {
            val engine = JsPluginEngine(
                hardeningManifest("function f(){ return f(); } function resolve(a){ f(); return '{}'; }"),
                instantBridge,
                maxStackBytes = 64L * 1024,
            )
            assertFailsWith<IllegalStateException> { engine.resolve("{}") }
        }
    }
}

/** Hardening regressions: cancellation, deadlines, caps (E1+). */
class JsEngineFetchBudgetTest {

    @Test
    fun blocking_fetch_is_released_by_call_timeout_not_engine_timeout() {
        runBlocking {
            val blocking = object : NetworkBridge {
                override suspend fun fetch(
                    url: String,
                    method: String,
                    headers: Map<String, String>,
                    body: ByteArray?,
                ): FetchResult = throw UnsupportedOperationException("use fetchWithTimeout")

                override suspend fun fetchWithTimeout(
                    url: String,
                    method: String,
                    headers: Map<String, String>,
                    body: ByteArray?,
                    timeoutMs: Long?,
                ): FetchResult {
                    // Blocks the thread like a trickling socket; only the
                    // handed-down call timeout releases it.
                    Thread.sleep(timeoutMs ?: 30_000L)
                    throw java.io.IOException("Call timed out after ${timeoutMs}ms")
                }
            }
            val engine = JsPluginEngine(
                hardeningManifest(
                    "function resolve(a){ __ufetch('https://x.example/', 'GET', '{}', null); return '{}'; }",
                ),
                blocking,
                timeoutMs = 600,
            )
            val started = System.nanoTime()
            val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            assertTrue(failure.message!!.contains("imed out"), failure.message)
            assertTrue(elapsedMs < 5_000, "fetch outlived its budget: ${elapsedMs}ms")
        }
    }

    @Test
    fun fetch_budget_shrinks_with_remaining_engine_deadline() {
        runBlocking {
            val budgets = mutableListOf<Long>()
            val bridge = object : NetworkBridge {
                override suspend fun fetch(
                    url: String,
                    method: String,
                    headers: Map<String, String>,
                    body: ByteArray?,
                ): FetchResult = FetchResult(200, "{}".toByteArray())

                override suspend fun fetchWithTimeout(
                    url: String,
                    method: String,
                    headers: Map<String, String>,
                    body: ByteArray?,
                    timeoutMs: Long?,
                ): FetchResult {
                    budgets += (timeoutMs ?: -1L)
                    return FetchResult(200, "{}".toByteArray())
                }
            }
            val engine = JsPluginEngine(
                hardeningManifest(
                    "function resolve(a){ __ufetch('https://x.example/1', 'GET', '{}', null);" +
                        " var s=Date.now(); while (Date.now()-s < 250) {}" +
                        " __ufetch('https://x.example/2', 'GET', '{}', null); return '{}'; }",
                ),
                bridge,
                timeoutMs = 10_000,
            )
            engine.resolve("{}")
            assertEquals(2, budgets.size)
            assertTrue(budgets.all { it in 1..10_000 }, budgets.toString())
            assertTrue(budgets[1] < budgets[0], budgets.toString())
        }
    }
}
class JsEngineCancellationTest {

    @Test
    fun caller_cancellation_propagates_as_cancellation_not_plugin_error() {
        runBlocking {
            val slowBridge = object : NetworkBridge {
                override suspend fun fetch(
                    url: String,
                    method: String,
                    headers: Map<String, String>,
                    body: ByteArray?,
                ): FetchResult {
                    delay(30_000)
                    return FetchResult(200, ByteArray(0))
                }
            }
            val engine = JsPluginEngine(
                hardeningManifest(
                    "function resolve(a){ __ufetch('https://x.example/', 'GET', '{}', null); return '{}'; }",
                ),
                slowBridge,
                timeoutMs = 30_000,
            )
            val deferred = async { engine.resolve("{}") }
            delay(150)
            deferred.cancel()
            assertFailsWith<CancellationException> { deferred.await() }
        }
    }

    @Test
    fun provider_cancellation_does_not_fall_back_in_registry() {
        runBlocking {
            val cancelling = JsStreamProvider(
                manifest = hardeningManifest(
                    "function resolve(a){ __ufetch('https://x.example/', 'GET', '{}', null); return '{}'; }",
                ),
                displayName = "First",
                network = object : NetworkBridge {
                    override suspend fun fetch(
                        url: String,
                        method: String,
                        headers: Map<String, String>,
                        body: ByteArray?,
                    ): FetchResult {
                        delay(30_000)
                        return FetchResult(200, ByteArray(0))
                    }
                },
            )
            val second = JsStreamProvider(
                manifest = hardeningManifest(
                    "function resolve(a){ return JSON.stringify({streamUrl:'https://ok.example/s.m3u8'}); }",
                ),
                displayName = "Second",
                network = instantBridge,
            )
            val registry = com.vayunmathur.uniflix.domain.PluginRegistry(
                listOf("a" to cancelling, "b" to second),
            )
            val deferred = async { registry.resolve(550, MediaType.MOVIE) }
            delay(150)
            deferred.cancel()
            // If cancellation were relabeled, the registry would try the
            // second provider and return Success instead of throwing here.
            assertFailsWith<CancellationException> { deferred.await() }
        }
    }
}
