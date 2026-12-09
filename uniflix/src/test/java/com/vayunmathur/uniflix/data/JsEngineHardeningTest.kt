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

    private class RecordingCrypto : WidevineCrypto {
        val encrypted = mutableListOf<ByteArray>()
        val closed = mutableListOf<ByteArray>()
        override fun provideKeyResponse(sessionId: ByteArray, keyResponse: ByteArray) = Unit
        override fun encrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, plain: ByteArray): ByteArray {
            encrypted += sessionId
            return plain
        }
        override fun decrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, cipher: ByteArray) = cipher
        override fun sign(sessionId: ByteArray, keyId: ByteArray, data: ByteArray) = data
        override fun verify(sessionId: ByteArray, keyId: ByteArray, data: ByteArray, signature: ByteArray) = true
        override fun closeSession(sessionId: ByteArray) { closed += sessionId }
    }

    private val hardeningWidevineJson =
        """{"keyRequest":"AQID","provisionRequest":"BAY=","duid":"BAU=",""" +
            """"sessionId":"c2Vzc2lvbg==","securityLevel":"L3"}"""

    private val b64DecodeJs =
        "function b64d(s){ var B='ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';" +
            " var o=[]; var acc=0,n=0; for(var i=0;i<s.length;i++){ var v=B.indexOf(s[i]); if(v<0) continue;" +
            " acc=(acc<<6)|v; n+=6; if(n>=8){ n-=8; o.push((acc>>n)&255); } } return new Uint8Array(o); }"

    @Test
    fun cdm_operations_reject_session_not_opened_by_this_call() { runBlocking {
        val crypto = RecordingCrypto()
        val engine = JsPluginEngine(
            hardeningManifest(
                "function resolve(a){ __uwv_encrypt(new Uint8Array([9,9,9]), new Uint8Array([1])," +
                    " new Uint8Array([0]), new Uint8Array([1])); return '{}'; }",
            ),
            hardeningBridge,
            widevineKeyRequest = { hardeningWidevineJson },
            widevineCrypto = crypto,
        )
        val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
        assertTrue(failure.message!!.contains("not opened by this call"), failure.message)
        assertEquals(0, crypto.encrypted.size, "foreign session must never reach the CDM")
    }
    }

    @Test
    fun cdm_operations_reject_session_from_another_call() { runBlocking {
        val crypto = RecordingCrypto()
        val opener = JsPluginEngine(
            hardeningManifest("function resolve(a){ __udrm_widevine_keyrequest(); return '{}'; }"),
            hardeningBridge,
            widevineKeyRequest = { hardeningWidevineJson },
            widevineCrypto = crypto,
        )
        opener.resolve("{}")
        assertEquals(1, crypto.closed.size, "first call still closes its session on return")
        val borrower = JsPluginEngine(
            hardeningManifest(
                "$b64DecodeJs function resolve(a){ var w = JSON.parse('$hardeningWidevineJson');" +
                    " __uwv_provide(b64d(w.sessionId), new Uint8Array([1])); return '{}'; }",
            ),
            hardeningBridge,
            widevineKeyRequest = { hardeningWidevineJson },
            widevineCrypto = crypto,
        )
        val failure = assertFailsWith<IllegalStateException> { borrower.resolve("{}") }
        assertTrue(failure.message!!.contains("not opened by this call"), failure.message)
    }
    }

    @Test
    fun cdm_operations_accept_session_opened_by_this_call() { runBlocking {
        val crypto = RecordingCrypto()
        val engine = JsPluginEngine(
            hardeningManifest(
                "$b64DecodeJs function resolve(a){ var w = JSON.parse(__udrm_widevine_keyrequest());" +
                    " __uwv_encrypt(b64d(w.sessionId), new Uint8Array([1]), new Uint8Array([0])," +
                    " new Uint8Array([7])); return '{}'; }",
            ),
            hardeningBridge,
            widevineKeyRequest = { hardeningWidevineJson },
            widevineCrypto = crypto,
        )
        engine.resolve("{}")
        assertEquals(1, crypto.encrypted.size)
        assertTrue(crypto.encrypted.single().contentEquals("session".toByteArray()))
        assertEquals(1, crypto.closed.size, "host still closes the session when the call returns")
    }
    }

    @Test
    fun error_mapping_uses_first_nonblank_line() { runBlocking {
        val engine = JsPluginEngine(
            hardeningManifest("function resolve(a){ throw '\\n\\n  actual failure here  '; }"),
            hardeningBridge,
        )
        val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
        assertTrue(failure.message!!.contains("actual failure here"), failure.message)
        assertFalse(failure.message!!.endsWith("error: "), failure.message)
        assertFalse(failure.message!!.contains("error: error"), failure.message)
    }
    }

    @Test
    fun error_mapping_falls_back_when_message_is_all_blank() { runBlocking {
        val engine = JsPluginEngine(
            hardeningManifest("function resolve(a){ throw new Error('   '); }"),
            hardeningBridge,
        )
        val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
        assertTrue(failure.message!!.contains("'Test' error:"), failure.message)
    }
    }

    // Minimal module: memory + alloc (returns 0) + spin (infinite loop) + dealloc.
    private val testWasmJs =
        "new Uint8Array([0,97,115,109,1,0,0,0,1,14,3,96,1,127,1,127,96,0,0,96,2,127,127,0," +
            "3,4,3,0,1,2,5,3,1,0,1,7,35,4,6,109,101,109,111,114,121,2,0,5,97,108,108,111,99,0,0," +
            "4,115,112,105,110,0,1,7,100,101,97,108,108,111,99,0,2,10,17,3,4,0,65,0,11,7,0,3,64," +
            "12,0,11,11,2,0,11])"

    @Test
    fun cdm_same_session_opened_twice_closes_twice() { runBlocking {
        val crypto = RecordingCrypto()
        val engine = JsPluginEngine(
            hardeningManifest(
                "$b64DecodeJs function resolve(a){ var w = JSON.parse(__udrm_widevine_keyrequest());" +
                    " __udrm_widevine_keyrequest(); __uwv_close(b64d(w.sessionId));" +
                    " __uwv_close(b64d(w.sessionId)); return '{}'; }",
            ),
            hardeningBridge,
            widevineKeyRequest = { hardeningWidevineJson },
            widevineCrypto = crypto,
        )
        engine.resolve("{}")
        assertEquals(2, crypto.closed.size, "each open retires with its own close, none left for cleanup")
    }
    }

    @Test
    fun wasm_within_budget_runs() { runBlocking {
        val engine = JsPluginEngine(
            hardeningManifest(
                "function resolve(a){ var h = __uwasm_new($testWasmJs);" +
                    " return JSON.stringify({p: __uwasm_call(h, 'alloc', [16])}); }",
            ),
            hardeningBridge,
        )
        assertEquals("""{"p":0}""", engine.resolve("{}"))
    }
    }

    @Test
    fun wasm_spinning_module_trips_instruction_budget() { runBlocking {
        val engine = JsPluginEngine(
            hardeningManifest(
                "function resolve(a){ var h = __uwasm_new($testWasmJs);" +
                    " __uwasm_call(h, 'spin', []); return '{}'; }",
            ),
            hardeningBridge,
        )
        val started = System.nanoTime()
        val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue(failure.message!!.contains("instruction budget"), failure.message)
        assertTrue(elapsedMs < 20_000, "spin took ${elapsedMs}ms to stop")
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
