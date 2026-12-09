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
class JsEngineHardeningTest {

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
