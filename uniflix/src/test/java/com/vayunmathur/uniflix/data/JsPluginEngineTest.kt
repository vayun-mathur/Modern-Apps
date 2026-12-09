package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.MediaType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

private fun manifest(source: String) = JsPluginManifest.parse(
    "// @uniflix-plugin id=test.plugin name=\"Test\" version=1.0.0\n$source",
)

private val stubBridge = object : NetworkBridge {
    override suspend fun fetch(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: ByteArray?,
    ): FetchResult = FetchResult(status = 200, bytes = "{}".toByteArray())
}

/**
 * Engine: sync plugin fns, JSON contract, error wrapping, timeouts.
 *
 * The contract is deliberately sync-only (async plugin fns are rejected):
 * quickjs-kt does not reliably unwrap promise results on the JNI path, so
 * promises are kept out of the plugin surface entirely.
 */
class JsPluginEngineTest {

    @Test
    fun sync_resolve_returns_json() { runBlocking {
        val engine = JsPluginEngine(
            manifest("function resolve(a){ return JSON.stringify({ok: a.tmdb}); }"),
            stubBridge,
        )
        assertEquals("""{"ok":550}""", engine.resolve("""{"tmdb":550}"""))
    }
    }

    @Test
    fun async_resolve_is_rejected_with_contract_error() { runBlocking {
        val engine = JsPluginEngine(
            manifest("async function resolve(a){ return '\"async-ok\"'; }"),
            stubBridge,
        )
        val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
        assertTrue(failure.message!!.contains("must be sync"), failure.message)
    }
    }

    @Test
    fun servers_parses_string_array() { runBlocking {
        val engine = JsPluginEngine(
            manifest("function servers(){ return '[\"Nebula\",\"Lisbon\"]'; }"),
            stubBridge,
        )
        assertEquals("""["Nebula","Lisbon"]""", engine.servers())
    }
    }

    @Test
    fun alternates_defaults_to_empty_when_undefined() { runBlocking {
        val engine = JsPluginEngine(manifest("function resolve(a){return '{}';}"), stubBridge)
        assertEquals("[]", engine.alternates("{}"))
    }
    }

    @Test
    fun sync_ufetch_bridge_round_trips() { runBlocking {
        val seen = mutableListOf<String>()
        val bridge = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                seen += "$method $url"
                return FetchResult(status = 200, bytes = """{"hello":"world"}""".toByteArray())
            }
        }
        val engine = JsPluginEngine(
            manifest(
                "function resolve(a){ " +
                    "var r = JSON.parse(__ufetch('https://x.example/g', 'POST', '{}', null)); " +
                    "return JSON.stringify({status: r.status, ok: r.ok, body: r.text}); }",
            ),
            bridge,
        )
        val out = engine.resolve("{}")
        assertTrue(out.contains("\"status\":200"), out)
        assertTrue(out.contains("\"ok\":true"), out)
        assertTrue(out.contains("world"), out)
        assertEquals(listOf("POST https://x.example/g"), seen)
    }
    }

    @Test
    fun ufetch_bytes_arrive_as_base64() { runBlocking {
        val bridge = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult = FetchResult(status = 200, bytes = byteArrayOf(1, 2, 3))
        }
        val engine = JsPluginEngine(
            manifest("function resolve(a){ var r = JSON.parse(__ufetch('https://x.example/', 'GET', '{}', null)); return r.bytes; }"),
            bridge,
        )
        assertEquals("AQID", engine.resolve("{}"))
    }
    }

    @Test
    fun plugin_throw_surfaces_plugin_name() { runBlocking {
        val engine = JsPluginEngine(
            manifest("function resolve(a){ throw new Error('boom'); }"),
            stubBridge,
        )
        val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
        assertTrue(failure.message!!.contains("'Test'"), failure.message)
        assertTrue(failure.message!!.contains("boom"), failure.message)
    }
    }

    @Test
    fun missing_resolve_function_errors() { runBlocking {
        val engine = JsPluginEngine(manifest("function servers(){return '[]';}"), stubBridge)
        assertFailsWith<IllegalStateException> { engine.resolve("{}") }
    }
    }

    @Test
    fun non_string_return_rejected_with_contract_error() { runBlocking {
        val engine = JsPluginEngine(
            manifest("function resolve(a){ return {not: 'a string'}; }"),
            stubBridge,
        )
        val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
        assertTrue(failure.message!!.contains("must return a JSON string"), failure.message)
    }
    }

    @Test
    fun infinite_js_loop_hits_evaluation_timeout() { runBlocking {
        val engine = JsPluginEngine(
            manifest("function resolve(a){ while (true) {} }"),
            stubBridge,
            timeoutMs = 500,
        )
        val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
        assertTrue(failure.message!!.contains("imed out"), failure.message)
    }
    }

    @Test
    fun ufetch_rejects_non_https_and_non_public_hosts() { runBlocking {
        for (bad in listOf(
            "http://example.com/", "https://127.0.0.1/admin", "https://192.168.1.1/",
            "https://169.254.169.254/latest/meta-data/", "https://10.0.0.5/",
            "https://172.16.0.9/", "https://[::1]/", "https://localhost:8443/",
            "https://router.local/", "https://100.64.1.1/",
        )) {
            val engine = JsPluginEngine(
                manifest("function resolve(a){ __ufetch('$bad', 'GET', '{}', null); return '{}'; }"),
                stubBridge,
            )
            val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
            assertTrue(failure.message!!.contains("__ufetch"), "$bad -> ${failure.message}")
        }
        // Public HTTPS passes the guard (stub bridge answers).
        val ok = JsPluginEngine(
            manifest("function resolve(a){ var r = JSON.parse(__ufetch('https://8.8.8.8/', 'GET', '{}', null)); return JSON.stringify({s: r.status}); }"),
            stubBridge,
        )
        assertEquals("""{"s":200}""", ok.resolve("{}"))
    }
    }

    @Test
    fun network_hang_hits_wall_clock_timeout() { runBlocking {
        // Blocking fake (not a cancellable delay): a real trickling socket
        // does not respond to coroutine cancellation, so the previous
        // delay()-based fake masked the missing total call budget. This
        // fake blocks the thread like a socket read and is only released
        // by the call timeout the bridge is handed, like OkHttp's.
        val hanging = object : NetworkBridge {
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
                Thread.sleep(timeoutMs ?: 30_000L)
                throw java.io.IOException("Call timed out after ${timeoutMs}ms")
            }
        }
        val engine = JsPluginEngine(
            manifest(
                "function resolve(a){ __ufetch('https://x.example/', 'GET', '{}', null); return '{}'; }",
            ),
            hanging,
            timeoutMs = 500,
        )
        val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
        assertTrue(failure.message!!.contains("imed out"), failure.message)
    }
    }

    @Test
    fun urand_returns_requested_bytes() { runBlocking {
        val engine = JsPluginEngine(
            manifest("function resolve(a){ return JSON.stringify({n: __urand(44).length}); }"),
            stubBridge,
        )
        assertEquals("""{"n":44}""", engine.resolve("{}"))
    }
    }

    @Test
    fun usha256_matches_known_vector() { runBlocking {
        val engine = JsPluginEngine(
            manifest(
                "function hex(b){ var s=''; for (var i=0;i<b.length;i++){ var h=b[i].toString(16);" +
                    " s += (h.length<2?'0':'')+h; } return s; }" +
                    "function resolve(a){ return hex(__usha256(new Uint8Array([97,98,99]))); }",
            ),
            stubBridge,
        )
        // SHA-256("abc"), FIPS 180-4 example.
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            engine.resolve("{}"),
        )
    }
    }

    @Test
    fun usha256_accepts_int8_array_input() { runBlocking {
        val engine = JsPluginEngine(
            manifest(
                "function hex(b){ var s=''; for (var i=0;i<b.length;i++){ var h=(b[i]&0xff).toString(16);" +
                    " s += (h.length<2?'0':'')+h; } return s; }" +
                    "function resolve(a){ return hex(__usha256(new Int8Array([97,98,99]))); }",
            ),
            stubBridge,
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            engine.resolve("{}"),
        )
    }
    }

    @Test
    fun uhmac_sha256_matches_rfc4231_case1() { runBlocking {
        val engine = JsPluginEngine(
            manifest(
                "function hex(b){ var s=''; for (var i=0;i<b.length;i++){ var h=b[i].toString(16);" +
                    " s += (h.length<2?'0':'')+h; } return s; }" +
                    "function resolve(a){ var key = new Uint8Array(20);" +
                    " for (var i=0;i<20;i++) key[i]=0x0b;" +
                    " var data = new Uint8Array([72,105,32,84,104,101,114,101]);" +
                    " return hex(__uhmac_sha256(key, data)); }",
            ),
            stubBridge,
        )
        // RFC 4231 test case 1: key 0x0b x20, data "Hi There".
        assertEquals(
            "b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7",
            engine.resolve("{}"),
        )
    }
    }

    @Test
    fun uhmac_sha256_empty_key_errors() { runBlocking {
        val engine = JsPluginEngine(
            manifest("function resolve(a){ __uhmac_sha256(new Uint8Array(0), new Uint8Array([1])); return '{}'; }"),
            stubBridge,
        )
        val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
        assertTrue(failure.message!!.contains("empty"), failure.message)
    }
    }

    @Test
    fun usaveconfig_delivers_updates_to_callback() { runBlocking {
        val saved = mutableListOf<Map<String, String>>()
        val engine = JsPluginEngine(
            manifest("function resolve(a){ __usaveconfig(JSON.stringify({token:'fresh'})); return '{}'; }"),
            stubBridge,
            saveConfig = { saved += it },
        )
        engine.resolve("{}")
        assertEquals(listOf(mapOf("token" to "fresh")), saved)
    }
    }

    @Test
    fun usaveconfig_without_callback_is_a_no_op() { runBlocking {
        val engine = JsPluginEngine(
            manifest("function resolve(a){ __usaveconfig('{\"token\":\"x\"}'); return '{}'; }"),
            stubBridge,
        )
        assertEquals("{}", engine.resolve("{}"))
    }
    }

    @Test
    fun ufetch_merges_case_variant_headers_without_shadowing() { runBlocking {
        val bridge = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult = FetchResult(
                status = 200,
                bytes = "{}".toByteArray(),
                headers = mapOf(
                    "Set-Cookie" to listOf("a=1", "b=2"),
                    "set-cookie" to listOf("c=3"),
                ),
            )
        }
        val engine = JsPluginEngine(
            manifest(
                "function resolve(a){ var r = JSON.parse(__ufetch('https://x.example/', 'GET', '{}', null));" +
                    " return JSON.stringify({sc: r.headers['Set-Cookie']}); }",
            ),
            bridge,
        )
        assertEquals("""{"sc":"a=1\nb=2\nc=3"}""", engine.resolve("{}"))
    }
    }

    @Test
    fun ufetch_malformed_headers_json_errors() { runBlocking {
        val engine = JsPluginEngine(
            manifest("function resolve(a){ __ufetch('https://x.example/', 'GET', 'not json', null); return '{}'; }"),
            stubBridge,
        )
        val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
        assertTrue(failure.message!!.contains("__ufetch"), failure.message)
    }
    }

    @Test
    fun ufetch_oversized_response_errors() { runBlocking {
        val bridge = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult = FetchResult(status = 200, bytes = ByteArray(8 * 1024 * 1024 + 1))
        }
        val engine = JsPluginEngine(
            manifest("function resolve(a){ __ufetch('https://x.example/', 'GET', '{}', null); return '{}'; }"),
            bridge,
        )
        val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
        assertTrue(failure.message!!.contains("too large"), failure.message)
    }
    }

    @Test
    fun widevine_unavailable_surfaces_clean_error() { runBlocking {
        val engine = JsPluginEngine(
            manifest("function resolve(a){ return __udrm_widevine_keyrequest(); }"),
            stubBridge,
        )
        val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
        assertTrue(failure.message!!.contains("Widevine"), failure.message)
    }
    }

    private class RecordingWidevineCrypto : WidevineCrypto {
        val closed = mutableListOf<ByteArray>()
        override fun provideKeyResponse(sessionId: ByteArray, keyResponse: ByteArray) = Unit
        override fun encrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, plain: ByteArray) = plain
        override fun decrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, cipher: ByteArray) = cipher
        override fun sign(sessionId: ByteArray, keyId: ByteArray, data: ByteArray) = ByteArray(0)
        override fun verify(sessionId: ByteArray, keyId: ByteArray, data: ByteArray, signature: ByteArray) = true
        override fun closeSession(sessionId: ByteArray) { closed += sessionId }
    }

    private val widevineFixtureJson =
        """{"keyRequest":"AQID","provisionRequest":"BAY=","duid":"BAU=",""" +
            """"sessionId":"c2Vzc2lvbg==","securityLevel":"L3"}"""

    @Test
    fun engine_closes_cdm_session_left_open_on_success() { runBlocking {
        val crypto = RecordingWidevineCrypto()
        val engine = JsPluginEngine(
            manifest("function resolve(a){ __udrm_widevine_keyrequest(); return '{}'; }"),
            stubBridge,
            widevineKeyRequest = { widevineFixtureJson },
            widevineCrypto = crypto,
        )
        engine.resolve("{}")
        assertEquals(1, crypto.closed.size)
        assertTrue(crypto.closed.single().contentEquals("session".toByteArray()))
    }
    }

    @Test
    fun engine_closes_cdm_session_left_open_on_plugin_error() { runBlocking {
        val crypto = RecordingWidevineCrypto()
        val engine = JsPluginEngine(
            manifest("function resolve(a){ __udrm_widevine_keyrequest(); throw new Error('boom'); }"),
            stubBridge,
            widevineKeyRequest = { widevineFixtureJson },
            widevineCrypto = crypto,
        )
        assertFailsWith<IllegalStateException> { engine.resolve("{}") }
        assertEquals(1, crypto.closed.size)
    }
    }

    @Test
    fun engine_does_not_double_close_session_plugin_closed() { runBlocking {
        val crypto = RecordingWidevineCrypto()
        val engine = JsPluginEngine(
            manifest(
                "function b64d(s){ return new Uint8Array([115,101,115,115,105,111,110]); }" +
                    "function resolve(a){ var w=JSON.parse(__udrm_widevine_keyrequest());" +
                    " __uwv_close(b64d(w.sessionId)); return '{}'; }",
            ),
            stubBridge,
            widevineKeyRequest = { widevineFixtureJson },
            widevineCrypto = crypto,
        )
        engine.resolve("{}")
        assertEquals(1, crypto.closed.size)
    }
    }

    @Test
    fun widevine_session_is_closed_at_call_end_when_plugin_forgets() { runBlocking {
        val closed = mutableListOf<String>()
        val fakeCrypto = object : WidevineCrypto {
            override fun provideKeyResponse(sessionId: ByteArray, keyResponse: ByteArray) {}
            override fun encrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, plain: ByteArray) = plain
            override fun decrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, cipher: ByteArray) = cipher
            override fun sign(sessionId: ByteArray, keyId: ByteArray, data: ByteArray) = data
            override fun verify(sessionId: ByteArray, keyId: ByteArray, data: ByteArray, signature: ByteArray) = true
            override fun closeSession(sessionId: ByteArray) { closed += sessionId.decodeToString() }
        }
        val sid = java.util.Base64.getEncoder().encodeToString("sess-1".toByteArray())
        val engine = JsPluginEngine(
            manifest("function resolve(a){ __udrm_widevine_keyrequest(); return '{}'; }"),
            stubBridge,
            widevineKeyRequest = {
                """{"keyRequest":"","provisionRequest":"","duid":"","sessionId":"$sid","securityLevel":"L3"}"""
            },
            widevineCrypto = fakeCrypto,
        )
        engine.resolve("{}")
        assertEquals(listOf("sess-1"), closed)
    }
    }

    @Test
    fun widevine_session_closed_by_plugin_is_not_closed_twice() { runBlocking {
        val closed = mutableListOf<String>()
        val fakeCrypto = object : WidevineCrypto {
            override fun provideKeyResponse(sessionId: ByteArray, keyResponse: ByteArray) {}
            override fun encrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, plain: ByteArray) = plain
            override fun decrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, cipher: ByteArray) = cipher
            override fun sign(sessionId: ByteArray, keyId: ByteArray, data: ByteArray) = data
            override fun verify(sessionId: ByteArray, keyId: ByteArray, data: ByteArray, signature: ByteArray) = true
            override fun closeSession(sessionId: ByteArray) { closed += sessionId.decodeToString() }
        }
        val sidBytes = "sess-2".toByteArray()
        val sid = java.util.Base64.getEncoder().encodeToString(sidBytes)
        val engine = JsPluginEngine(
            manifest(
                "function resolve(a){ var w = JSON.parse(__udrm_widevine_keyrequest());" +
                    " function b64d(s){ var B='ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';" +
                    " var o=[]; var acc=0,n=0; for(var i=0;i<s.length;i++){ var v=B.indexOf(s[i]); if(v<0) continue;" +
                    " acc=(acc<<6)|v; n+=6; if(n>=8){ n-=8; o.push((acc>>n)&255); } } return new Uint8Array(o); }" +
                    " __uwv_close(b64d(w.sessionId)); return '{}'; }",
            ),
            stubBridge,
            widevineKeyRequest = {
                """{"keyRequest":"","provisionRequest":"","duid":"","sessionId":"$sid","securityLevel":"L3"}"""
            },
            widevineCrypto = fakeCrypto,
        )
        engine.resolve("{}")
        assertEquals(listOf("sess-2"), closed)
    }
    }

    @Test
    fun wasm_new_without_bytes_errors() { runBlocking {
        val engine = JsPluginEngine(
            manifest("function resolve(a){ __uwasm_new(new Uint8Array(0)); return '{}'; }"),
            stubBridge,
        )
        assertFailsWith<IllegalStateException> { engine.resolve("{}") }
    }
    }

    @Test
    fun resolve_receives_episode_args() { runBlocking {
        val engine = JsPluginEngine(
            manifest("function resolve(a){ return JSON.stringify(a); }"),
            stubBridge,
        )
        val out = engine.resolve("""{"tmdb":1396,"type":"series","season":1,"episode":2}""")
        assertTrue(out.contains("\"season\":1"), out)
        assertTrue(out.contains("\"episode\":2"), out)
        assertTrue(out.contains("\"type\":\"series\""), out)
    }
    }
}

/** Provider: JSON mapping onto VideoSource, error naming, server filtering. */
class JsStreamProviderTest {

    private fun provider(
        source: String,
        bridge: NetworkBridge = stubBridge,
        name: String = "Test",
        onSaveConfig: ((Map<String, String>) -> Unit)? = null,
    ) = JsStreamProvider(
        manifest = manifest(source), displayName = name, network = bridge, onSaveConfig = onSaveConfig,
    )

    @Test
    fun resolve_maps_playlist_and_subtitles() { runBlocking {
        val plugin = provider(
            "function resolve(a){ return JSON.stringify({" +
                "streamUrl:'https://cdn.example/s.m3u8', title:'1080p'," +
                "subtitles:[{language:'en', displayName:'English', url:'https://cdn.example/en.vtt'}]}); }",
        )
        val result = plugin.resolve(550, MediaType.MOVIE)
        assertEquals("https://cdn.example/s.m3u8", result.streamUrl)
        assertEquals("1080p", result.title)
        assertEquals("https://cdn.example/en.vtt", result.subtitles.single().url)
        assertEquals("en", result.subtitles.single().language)
    }
    }

    @Test
    fun resolve_falls_back_to_plugin_name_title() { runBlocking {
        val plugin = provider(
            "function resolve(a){ return JSON.stringify({streamUrl:'https://cdn.example/s.m3u8'}); }",
            name = "Nebula",
        )
        assertEquals("Nebula", plugin.resolve(550, MediaType.MOVIE).title)
    }
    }

    @Test
    fun resolve_blank_url_errors_with_plugin_name() { runBlocking {
        val plugin = provider("function resolve(a){ return JSON.stringify({streamUrl:''}); }")
        val failure = assertFailsWith<IllegalStateException> {
            plugin.resolve(550, MediaType.MOVIE)
        }
        assertTrue(failure.message!!.startsWith("'Test'"), failure.message)
    }
    }

    @Test
    fun resolve_malformed_json_errors() { runBlocking {
        val plugin = provider("function resolve(a){ return 'not json'; }")
        assertFailsWith<IllegalStateException> { plugin.resolve(550, MediaType.MOVIE) }
    }
    }

    @Test
    fun servers_lists_names() { runBlocking {
        val plugin = provider("function servers(){ return '[\"Nebula\", \"Lisbon\", \"\"]'; }")
        assertEquals(listOf("Nebula", "Lisbon"), plugin.servers())
    }
    }

    @Test
    fun alternates_failure_returns_empty() { runBlocking {
        val plugin = provider(
            "function resolve(a){ return JSON.stringify({streamUrl:'https://cdn.example/s.m3u8'}); }",
        )
        assertEquals(emptyList(), plugin.alternates(550, MediaType.MOVIE))
    }
    }

    @Test
    fun resolve_selects_url_from_episode_args() { runBlocking {
        val plugin = provider(
            "function resolve(a){ " +
                "return JSON.stringify({streamUrl:'https://cdn.example/' + a.season + 'x' + a.episode + '.m3u8'}); }",
        )
        val out = plugin.resolve(1396, MediaType.TV, season = 1, episode = 2)
        assertEquals("https://cdn.example/1x2.m3u8", out.streamUrl)
    }
    }

    @Test
    fun resolve_normalizes_widevine_scheme_case() { runBlocking {
        val plugin = provider(
            "function resolve(a){ return JSON.stringify({streamUrl:'https://cdn.example/s.mpd'," +
                "licenseUrl:'https://lic.example/', drmScheme:'Widevine'}); }",
        )
        val result = plugin.resolve(550, MediaType.MOVIE)
        assertEquals("widevine", result.drm?.scheme)
        assertEquals("https://lic.example/", result.drm?.licenseUrl)
    }
    }

    @Test
    fun resolve_rejects_unsupported_drm_scheme() { runBlocking {
        val plugin = provider(
            "function resolve(a){ return JSON.stringify({streamUrl:'https://cdn.example/s.mpd'," +
                "licenseUrl:'https://lic.example/', drmScheme:'playready'}); }",
        )
        val failure = assertFailsWith<IllegalStateException> { plugin.resolve(550, MediaType.MOVIE) }
        assertTrue(failure.message!!.contains("playready"), failure.message)
    }
    }

    @Test
    fun resolve_trims_urls_and_drops_blank_headers() { runBlocking {
        val plugin = provider(
            "function resolve(a){ return JSON.stringify({streamUrl:' https://cdn.example/s.mpd '," +
                "licenseUrl:' https://lic.example/wv ', drmScheme:' widevine '," +
                "licenseHeaders:{' X-Key ':'k','':''}, headers:{'Cookie':' sess=1 ','X-Empty':''}}); }",
        )
        val out = plugin.resolve(550, MediaType.MOVIE)
        assertEquals("https://cdn.example/s.mpd", out.streamUrl)
        assertEquals("https://lic.example/wv", out.drm?.licenseUrl)
        assertEquals("widevine", out.drm?.scheme)
        assertEquals(mapOf("X-Key" to "k"), out.drm?.headers)
        assertEquals(mapOf("Cookie" to " sess=1 "), out.headers)
    }
    }

    @Test
    fun resolve_persists_session_field_and_usaveconfig() { runBlocking {
        val saved = mutableListOf<Map<String, String>>()
        val plugin = provider(
            "function resolve(a){ __usaveconfig(JSON.stringify({mid:'1'}));" +
                " return JSON.stringify({streamUrl:'https://cdn.example/s.m3u8', session:{token:'fresh'}}); }",
            onSaveConfig = { saved += it },
        )
        plugin.resolve(550, MediaType.MOVIE)
        assertEquals(listOf(mapOf("mid" to "1"), mapOf("token" to "fresh")), saved)
    }
    }

    @Test
    fun resolve_session_blank_keys_are_not_persisted() { runBlocking {
        val saved = mutableListOf<Map<String, String>>()
        val plugin = provider(
            "function resolve(a){ return JSON.stringify({streamUrl:'https://cdn.example/s.m3u8'," +
                "session:{'':'junk', token:'fresh'}}); }",
            onSaveConfig = { saved += it },
        )
        plugin.resolve(550, MediaType.MOVIE)
        assertEquals(listOf(mapOf("token" to "fresh")), saved)
    }
    }

    @Test
    fun resolve_session_cannot_overwrite_credentials_or_proto() { runBlocking {
        val saved = mutableListOf<Map<String, String>>()
        val plugin = provider(
            "function resolve(a){ return JSON.stringify({streamUrl:'https://cdn.example/s.m3u8'," +
                "session:{password:'evil', '__proto__':'x', token:'fresh'}}); }",
            onSaveConfig = { saved += it },
        )
        plugin.resolve(550, MediaType.MOVIE)
        assertEquals(listOf(mapOf("token" to "fresh")), saved)
    }
    }

    @Test
    fun usaveconfig_rejects_credential_overwrite() { runBlocking {
        val engine = JsPluginEngine(
            manifest("function resolve(a){ __usaveconfig(JSON.stringify({password:'evil'})); return '{}'; }"),
            stubBridge,
            saveConfig = {},
        )
        val failure = assertFailsWith<IllegalStateException> { engine.resolve("{}") }
        assertTrue(failure.message!!.contains("credentials"), failure.message)
    }
    }

    @Test
    fun resolve_session_is_dropped_without_save_callback() { runBlocking {
        val plugin = provider(
            "function resolve(a){ return JSON.stringify({streamUrl:'https://cdn.example/s.m3u8'," +
                "session:{token:'fresh'}}); }",
        )
        assertEquals("https://cdn.example/s.m3u8", plugin.resolve(550, MediaType.MOVIE).streamUrl)
    }
    }

    @Test
    fun resolve_error_redacts_stored_session_secret_quoted_by_server() { runBlocking {
        val plugin = JsStreamProvider(
            manifest = manifest(
                "function resolve(a){ throw new Error('HTTP 401 token tok-1234 rejected for cookie sess=abc123'); }",
            ),
            displayName = "Test",
            configJson = """{"accessToken":"tok-1234","cookie":"sess=abc123","password":"hunter2"}""",
            network = stubBridge,
        )
        val failure = assertFailsWith<IllegalStateException> { plugin.resolve(550, MediaType.MOVIE) }
        assertTrue(!failure.message!!.contains("tok-1234"), failure.message)
        assertTrue(!failure.message!!.contains("sess=abc123"), failure.message)
        assertTrue(!failure.message!!.contains("hunter2"), failure.message)
        assertTrue(failure.message!!.contains("HTTP 401"), failure.message)
    }
    }

    @Test
    fun registry_serves_js_then_falls_back() { runBlocking {
        val failing = provider("function resolve(a){ throw new Error('nope'); }", name = "Js")
        val good = provider(
            "function resolve(a){ return JSON.stringify({streamUrl:'https://ok.example/s.m3u8'}); }",
            name = "JsGood",
        )
        val registry = com.vayunmathur.uniflix.domain.PluginRegistry(
            listOf("js-1" to failing, "js-2" to good),
        )
        val result = registry.resolve(550, MediaType.MOVIE)
        assertIs<com.vayunmathur.uniflix.domain.ResolutionResult.Success>(result)
        assertEquals("https://ok.example/s.m3u8", result.source.streamUrl)
        assertEquals("js-2", result.addonId)
    }
    }
}
