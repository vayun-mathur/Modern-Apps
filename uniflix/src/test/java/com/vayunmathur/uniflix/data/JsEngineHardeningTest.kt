package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.MediaType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

private fun hardeningManifest(source: String) = JsPluginManifest.parse(
    "// @uniflix-plugin id=test.plugin name=\"Test\" version=1.0.0\n$source",
)

private val hardeningBridge = object : NetworkBridge {
    override suspend fun fetch(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: ByteArray?,
    ): FetchResult = FetchResult(status = 200, bytes = "{}".toByteArray())
}

/** Host hardening: SSRF literal forms, redirect policy, session/config bounds. */
class JsEngineHardeningTest {

    @Test
    fun non_public_ipv4_literal_forms_are_rejected() {
        for (host in listOf(
            "127.0.0.1", "127.1", "127.0.1", "2130706433", "0x7f.0.0.1", "0x7f000001",
            "0177.0.0.1", "10.1", "0xa.0.0.1", "192.168.0.1", "169.254.169.254",
            "0.0.0.0", "224.0.0.1", "100.64.0.1", "172.16.5.4",
        )) {
            assertTrue(isNonPublicIpLiteral(host), host)
        }
    }

    @Test
    fun public_ipv4_literal_forms_are_allowed() {
        for (host in listOf(
            "8.8.8.8", "1.1.1.1", "93.184.216.34", "0x08080808", "172.15.0.1",
            "172.32.0.1", "100.63.0.1", "11.0.0.1", "192.167.0.1",
        )) {
            assertFalse(isNonPublicIpLiteral(host), host)
        }
    }

    @Test
    fun non_public_ipv6_literal_forms_are_rejected() {
        for (host in listOf(
            "::1", "::", "fe80::1", "fd00::1", "fc00::1", "ff02::1",
            "[::1]", "[fd12:3456::1]", "::ffff:127.0.0.1", "::ffff:7f00:1",
            "::ffff:a9fe:a9fe", "::ffff:10.0.0.1", "::ffff:c0a8:101",
        )) {
            assertTrue(isNonPublicIpLiteral(host), host)
        }
    }

    @Test
    fun usaveconfig_credential_block_is_case_insensitive() { runBlocking {
        for (key in listOf("UserName", "PASSWORD", "PaSsWoRd")) {
            val engine = JsPluginEngine(
                hardeningManifest(
                    "function resolve(a){ __usaveconfig(JSON.stringify({$key:'evil'})); return '{}'; }",
                ),
                hardeningBridge,
                saveConfig = {},
            )
            val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
            assertTrue(failure.message!!.contains("credentials"), "$key -> ${failure.message}")
        }
        // Prototype-named keys stay rejected in any case, real saves pass.
        val proto = JsPluginEngine(
            hardeningManifest(
                "function resolve(a){ __usaveconfig(JSON.stringify({CONSTRUCTOR:'x'})); return '{}'; }",
            ),
            hardeningBridge,
            saveConfig = {},
        )
        assertFailsWith<IllegalStateException> { proto.resolve("{}") }
        val saved = mutableListOf<Map<String, String>>()
        JsPluginEngine(
            hardeningManifest(
                "function resolve(a){ __usaveconfig(JSON.stringify({Token:'fresh'})); return '{}'; }",
            ),
            hardeningBridge,
            saveConfig = { saved += it },
        ).resolve("{}")
        assertEquals(listOf(mapOf("Token" to "fresh")), saved)
    }
    }

    @Test
    fun resolve_session_credential_drop_is_case_insensitive() { runBlocking {
        val saved = mutableListOf<Map<String, String>>()
        val plugin = JsStreamProvider(
            manifest = hardeningManifest(
                "function resolve(a){ return JSON.stringify({streamUrl:'https://cdn.example/s.m3u8'," +
                    "session:{PaSsWoRd:'evil', USERNAME:'evil', '__PROTO__':'x', token:'fresh'}}); }",
            ),
            displayName = "Test",
            network = hardeningBridge,
            onSaveConfig = { saved += it },
        )
        plugin.resolve(550, MediaType.MOVIE)
        assertEquals(listOf(mapOf("token" to "fresh")), saved)
    }
    }

    private class MappingBridge(
        private val handler: (String) -> FetchResult,
    ) : NetworkBridge {
        val seen = mutableListOf<Triple<String, String, Map<String, String>>>()

        override suspend fun fetch(
            url: String,
            method: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): FetchResult {
            seen += Triple(url, method, headers)
            return handler(url)
        }
    }

    private fun redirectEngine(bridge: NetworkBridge) = JsPluginEngine(
        hardeningManifest(
            "function resolve(a){ var r = JSON.parse(__ufetch('https://good.example/start', 'GET'," +
                " JSON.stringify({'X-Token':'abc'}), null));" +
                " return JSON.stringify({s: r.status, t: r.text}); }",
        ),
        bridge,
    )

    @Test
    fun redirect_to_private_host_is_rejected() { runBlocking {
        val bridge = MappingBridge {
            FetchResult(302, ByteArray(0), mapOf("Location" to listOf("https://169.254.169.254/latest")))
        }
        val failure = assertFailsWith<IllegalStateException> { redirectEngine(bridge).resolve("{}") }
        assertTrue(failure.message!!.contains("__ufetch"), failure.message)
        assertEquals(1, bridge.seen.size, "private hop must never be fetched")
    }
    }

    @Test
    fun redirect_https_to_http_is_rejected() { runBlocking {
        val bridge = MappingBridge {
            FetchResult(302, ByteArray(0), mapOf("Location" to listOf("http://good.example/insecure")))
        }
        val failure = assertFailsWith<IllegalStateException> { redirectEngine(bridge).resolve("{}") }
        assertTrue(failure.message!!.contains("__ufetch"), failure.message)
        assertEquals(1, bridge.seen.size)
    }
    }

    @Test
    fun redirect_same_host_keeps_headers_and_returns_final() { runBlocking {
        val bridge = MappingBridge { url ->
            if (url.endsWith("/start")) {
                FetchResult(302, ByteArray(0), mapOf("Location" to listOf("/final")))
            } else {
                FetchResult(200, "final-body".toByteArray())
            }
        }
        assertEquals("""{"s":200,"t":"final-body"}""", redirectEngine(bridge).resolve("{}"))
        assertEquals("https://good.example/final", bridge.seen[1].first)
        assertEquals(mapOf("X-Token" to "abc"), bridge.seen[1].third)
    }
    }

    @Test
    fun redirect_cross_host_drops_headers() { runBlocking {
        val bridge = MappingBridge { url ->
            if (url.contains("good.example")) {
                FetchResult(301, ByteArray(0), mapOf("Location" to listOf("https://other.example/final")))
            } else {
                FetchResult(200, "other-body".toByteArray())
            }
        }
        assertEquals("""{"s":200,"t":"other-body"}""", redirectEngine(bridge).resolve("{}"))
        assertEquals(emptyMap<String, String>(), bridge.seen[1].third)
    }
    }

    @Test
    fun redirect_chain_beyond_five_hops_is_rejected() { runBlocking {
        val bridge = MappingBridge { url ->
            val n = url.substringAfterLast('/').toIntOrNull() ?: 0
            FetchResult(302, ByteArray(0), mapOf("Location" to listOf("/${n + 1}")))
        }
        val engine = JsPluginEngine(
            hardeningManifest(
                "function resolve(a){ __ufetch('https://good.example/0', 'GET', '{}', null); return '{}'; }",
            ),
            bridge,
        )
        val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
        assertTrue(failure.message!!.contains("too many redirects"), failure.message)
        assertEquals(6, bridge.seen.size, "initial fetch plus five followed hops")
    }
    }

    @Test
    fun public_ipv6_and_dns_names_are_allowed() {
        assertFalse(isNonPublicIpLiteral("2606:4700:4700::1111"))
        assertFalse(isNonPublicIpLiteral("example.com"))
        assertFalse(isNonPublicIpLiteral("cafe"))
        assertFalse(isNonPublicIpLiteral("999.1.1.1"))
    }
}
