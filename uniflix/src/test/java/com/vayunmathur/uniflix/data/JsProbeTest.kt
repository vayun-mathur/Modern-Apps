package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Host probe contract: optional `probe()`, login/servers fallback when absent. */
class JsProbeTest {

    private fun provider(source: String, config: String = "{}"): JsStreamProvider =
        JsStreamProvider(
            manifest = JsPluginManifest.parse(
                "// @uniflix-plugin id=test.plugin name=\"Test\" version=1.0.0\n$source",
            ),
            displayName = "Test",
            configJson = config,
            network = object : NetworkBridge {
                override suspend fun fetch(
                    url: String,
                    method: String,
                    headers: Map<String, String>,
                    body: ByteArray?,
                ): FetchResult = FetchResult(status = 200, bytes = "{}".toByteArray())
            },
        )

    @Test
    fun probe_result_is_parsed_and_session_persisted() { runBlocking {
        val saved = mutableListOf<Map<String, String>>()
        val p = JsStreamProvider(
            manifest = JsPluginManifest.parse(
                "// @uniflix-plugin id=test.plugin name=\"Test\" version=1.0.0\n" +
                    "function probe(c){ return JSON.stringify({ok:true, stage:'search', " +
                    "detail:'found 42', session:{accessToken:'tok-1'}}); }",
            ),
            displayName = "Test",
            configJson = "{}",
            network = object : NetworkBridge {
                override suspend fun fetch(
                    url: String,
                    method: String,
                    headers: Map<String, String>,
                    body: ByteArray?,
                ): FetchResult = FetchResult(status = 200, bytes = "{}".toByteArray())
            },
            onSaveConfig = { saved += it },
        )
        val result = p.probe()
        assertTrue(result.ok)
        assertEquals("search", result.stage)
        assertEquals("found 42", result.detail)
        assertEquals(listOf(mapOf("accessToken" to "tok-1")), saved)
    }
    }

    @Test
    fun probe_absent_with_credentials_falls_back_to_login() { runBlocking {
        val p = provider(
            "function login(c){ return JSON.stringify({cookie:'sess=1'}); }",
            config = """{"username":"u@example.com","password":"pw"}""",
        )
        val result = p.probe()
        assertTrue(result.ok)
        assertEquals("login", result.stage)
    }
    }

    @Test
    fun probe_absent_without_credentials_falls_back_to_servers() { runBlocking {
        val p = provider("function servers(){ return JSON.stringify(['Test']); }")
        val result = p.probe()
        assertTrue(result.ok)
        assertEquals("servers", result.stage)
    }
    }

    @Test
    fun probe_fallback_shares_one_overall_cap() { runBlocking {
        // No probe(): the fallback login hangs on the network. Without a
        // shared cap this would run a fresh 30s engine budget; with the
        // 400ms probe budget it must fail fast with the engine timeout.
        val p = JsStreamProvider(
            manifest = JsPluginManifest.parse(
                "// @uniflix-plugin id=test.plugin name=\"Test\" version=1.0.0\n" +
                    "function login(c){ __ufetch('https://x.example/', 'GET', '{}', null);" +
                    " return JSON.stringify({cookie:'s=1'}); }",
            ),
            displayName = "Test",
            configJson = """{"username":"u@example.com","password":"pw"}""",
            network = object : NetworkBridge {
                override suspend fun fetch(
                    url: String,
                    method: String,
                    headers: Map<String, String>,
                    body: ByteArray?,
                ): FetchResult {
                    kotlinx.coroutines.delay(10_000)
                    return FetchResult(status = 200, bytes = "{}".toByteArray())
                }
            },
            probeBudgetMs = 400,
        )
        val started = System.nanoTime()
        val failure = kotlin.test.assertFailsWith<IllegalStateException> { p.probe() }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue(failure.message!!.contains("imed out"), failure.message)
        assertTrue(elapsedMs < 5_000, "probe took ${elapsedMs}ms")
    }
    }

    @Test
    fun probe_failure_is_reported_not_thrown() { runBlocking {
        val p = provider(
            "function probe(c){ return JSON.stringify({ok:false, stage:'session', detail:'token expired'}); }",
        )
        val result = p.probe()
        assertFalse(result.ok)
        assertEquals("session", result.stage)
        assertEquals("token expired", result.detail)
    }
    }
}
