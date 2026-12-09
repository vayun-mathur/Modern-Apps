package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.MediaType
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** The shipped Max plugin file, driven through the real JS engine with a stubbed network. */
class MaxPluginTest {

    private fun pluginSource(): String {
        val candidates = listOf(File("plugins/max.js"), File("uniflix/plugins/max.js"))
        val file = candidates.firstOrNull { it.isFile }
            ?: error("max.js not found from ${File(".").absolutePath}")
        return file.readText()
    }

    private fun bridge() = object : NetworkBridge {
        val loginHeaders = mutableListOf<Map<String, String>>()
        val labsHeaders = mutableListOf<Map<String, String>>()
        val loginUrls = mutableListOf<String>()
        val profileUrls = mutableListOf<String>()
        override suspend fun fetch(
            url: String,
            method: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): FetchResult {
            val payload = when {
                "session-context/headwaiter" in url ->
                    """{"routing":{"homeMarket":"amer","tenant":"beam"}}"""
                "feature-flags/decisions" in url -> {
                    labsHeaders += headers
                    """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}}}"""
                }
                "/login" in url && "v2_token" !in url -> {
                    loginHeaders += headers
                    loginUrls += url
                    """{"data":{"attributes":{"realm":null,"token":"gi-tok"}}}"""
                }
                "v2_token" in url && headers["Authorization"] == "Bearer gi-tok" ->
                    """{"data":{"attributes":{"token":"access-tok"}},"included":[{"attributes":{"token":"refresh-tok"}}]}"""
                "v2_token" in url ->
                    """{"data":{"attributes":{"anonymous":true,"realm":"bolt","token":"anon-tok"}}}"""
                "profiles/selected" in url -> {
                    profileUrls += url
                    """{"id":"prof-1","profileName":"Main","isDefault":true}"""
                }
                "search/result" in url ->
                    """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"},{"id":"show-sop","name":"The Sopranos","showType":"series"}]}}"""
                "playbackInfo" in url ->
                    """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":true,"schemes":{"widevine":{"licenseUrl":"https://lic.example/wv"}}}}"""
                else -> return FetchResult(status = 404, bytes = ByteArray(0))
            }
            val respHeaders = when {
                "session-context/headwaiter" in url -> mapOf("x-wbd-session-state" to listOf("state-boot"))
                "feature-flags/decisions" in url -> mapOf("x-wbd-session-state" to listOf("state-labs"))
                "v2_token" in url && headers["Authorization"] != "Bearer gi-tok" ->
                    mapOf("x-wbd-session-state" to listOf("state-anon"), "x-wbd-refresh" to listOf("bootstrap"))
                else -> emptyMap()
            }
            return FetchResult(status = 200, bytes = payload.toByteArray(), headers = respHeaders)
        }
    }

    private fun provider(
        config: String,
        network: NetworkBridge,
        widevineKeyRequest: (() -> String)? = null,
        widevineCrypto: WidevineCrypto? = null,
    ) = JsStreamProvider(
        manifest = JsPluginManifest.parse(pluginSource()),
        displayName = "Max",
        configJson = config,
        network = network,
        titleFor = { _, _ -> "Space Show" to 2024 },
        widevineKeyRequest = widevineKeyRequest,
        widevineCrypto = widevineCrypto,
    )

    @Test
    fun login_signs_and_exchanges_tokens() { runBlocking {
        val b = bridge()
        val session = provider("""{"username":"viewer@example.com","password":"secret"}""", b).login()
        assertEquals("access-tok", session["accessToken"])
        assertEquals("refresh-tok", session["refreshToken"])
        assertEquals("prof-1", session["profileId"])
        // Labs ran with the anonymous Bolt token and the disco headers
        // the app's BoltHeadersInterceptor adds to every Beam request.
        assertEquals("Bearer anon-tok", b.labsHeaders.single()["Authorization"])
        assertEquals("realm=bolt,bid=beam,features=ar,rr", b.labsHeaders.single()["x-disco-params"])
        assertTrue(b.labsHeaders.single()["x-device-info"]!!.startsWith("BEAM-Android/22.1.0 (Google/Pixel 9 Pro XL; ANDROID/17; "), b.labsHeaders.single()["x-device-info"])
        // Bootstrap routing sent the login to the home-market host.
        assertTrue(b.loginUrls.single().startsWith("https://default.any-amer.prd.api.discomax.com/login"), b.loginUrls.single())
        // Session-state from the anon/bootstrap/labs responses is echoed
        // onward, and the persisted fingerprint GUID is on every request.
        assertEquals("state-boot", b.labsHeaders.single()["x-wbd-session-state"])
        assertEquals("state-labs", b.loginHeaders.single()["x-wbd-session-state"])
        val fp = b.labsHeaders.single()["x-fingerprint-id"]!!
        assertTrue(fp.length >= 32 && fp.all { it in '0'..'9' || it in 'a'..'f' || it == '-' }, fp)
        assertEquals(fp, b.loginHeaders.single()["x-fingerprint-id"])
        assertEquals(fp, session["fingerprintId"])
        assertEquals("state-labs", session["sessionState"])
        // /users routes to the bootstrap tenant host (beam-amer).
        assertTrue(b.profileUrls.single().startsWith("https://default.beam-amer.prd.api.discomax.com/users/me/profiles/selected"), b.profileUrls.single())
        // Bolt signing header shape: <keyId>:<tsSeconds>:<hex, no leading zeros>.
        val sig = b.loginHeaders.single()["x-disco-client-id"]!!
        val parts = sig.split(":")
        assertEquals("key-1", parts[0])
        assertTrue(parts[1].all { it.isDigit() } && parts[1].length >= 9, sig)
        assertTrue(parts[2].isNotEmpty() && parts[2].all { it in '0'..'9' || it in 'a'..'f' }, sig)
    }
    }

    @Test
    fun end_to_end_resolve_runs_full_sequence_in_order() { runBlocking {
        // One fresh resolve from credentials only, through the real
        // plugin, with every network step captured in call order. This
        // pins the whole happy path (anon token -> bootstrap -> labs ->
        // login -> token exchange -> profiles -> search -> playback)
        // so a redundant or misordered step shows up as a list diff.
        val calls = mutableListOf<String>()
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val label = when {
                    "session-context/headwaiter" in url -> "bootstrap"
                    "feature-flags/decisions" in url -> "labs"
                    "v2_token" in url && headers["Authorization"] == "Bearer gi-tok" -> "v2_token"
                    "v2_token" in url -> "anon-token"
                    "/login" in url -> "login"
                    "profiles" in url -> "profiles"
                    "search/result" in url -> "search"
                    "playbackInfo" in url -> "playback"
                    else -> "other:$url"
                }
                calls += label
                val payload = when (label) {
                    "bootstrap" -> """{"routing":{"homeMarket":"amer","tenant":"beam"}}"""
                    "labs" -> """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}}}"""
                    "login" -> """{"data":{"attributes":{"token":"gi-tok"}}}"""
                    "v2_token" ->
                        """{"data":{"attributes":{"token":"access-tok"}},"included":[{"attributes":{"token":"refresh-tok"}}]}"""
                    "anon-token" -> """{"data":{"attributes":{"token":"anon-tok"}}}"""
                    "profiles" -> """{"id":"prof-1","profileName":"Main","isDefault":true}"""
                    "search" ->
                        """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}"""
                    "playback" ->
                        """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":true,"schemes":{"widevine":{"licenseUrl":"https://lic.example/wv"}}}}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val source = provider("""{"username":"viewer@example.com","password":"secret"}""", b)
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals(
            listOf("anon-token", "bootstrap", "labs", "login", "v2_token", "profiles", "search", "playback"),
            calls,
        )
        assertEquals("https://cdn.example/max.mpd", source.streamUrl)
        assertEquals("https://lic.example/wv", source.drm?.licenseUrl)
        assertEquals("Bearer access-tok", source.headers["Authorization"])
    }
    }

    @Test
    fun v1_config_with_only_tokens_and_device_still_resolves() { runBlocking {
        // A config written by v1.0.0 of the plugin carries only
        // accessToken/refreshToken/deviceId: no keyId/hmacKey, no
        // anonToken, no profile/market/session fields. A still-valid
        // access token must resolve directly (no forced re-login, no
        // labs/anon minting) and the stored device id must be reused.
        var playBody = ""
        var authCalls = 0
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "feature-flags/decisions" in url || "/login" in url || "v2_token" in url -> { authCalls++; return FetchResult(status = 500, bytes = ByteArray(0)) }
                    "search/result" in url -> """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}"""
                    "playbackInfo" in url -> { playBody = body?.decodeToString() ?: ""; """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":false}}""" }
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val source = provider(
            """{"accessToken":"access-tok","refreshToken":"refresh-tok","deviceId":"dev-v1-1234"}""", b,
        ).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/max.mpd", source.streamUrl)
        assertEquals(0, authCalls)
        assertTrue(playBody.contains("\"deviceId\":\"dev-v1-1234\""), playBody)
    }
    }

    @Test
    fun v1_session_without_key_or_anon_relogs_in_via_labs() { runBlocking {
        // Same v1-shaped stored session (only the three token/device
        // fields, plus the credentials the viewer signs in with), but
        // the access token is an expired JWT and the refresh exchange
        // no longer yields a token. The re-login must take the labs
        // path for the missing keyId/hmacKey and mint the missing
        // anonymous token, in that order, then resolve.
        fun b64url(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        val expired = "h." + b64url("""{"exp":1}""") + ".s"
        val b = bridge()
        val source = provider(
            """{"username":"viewer@example.com","password":"secret","accessToken":"$expired","refreshToken":"refresh-tok","deviceId":"dev-v1-1234"}""",
            b,
        ).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/max.mpd", source.streamUrl)
        assertEquals(1, b.loginUrls.size)
        assertEquals("Bearer anon-tok", b.labsHeaders.single()["Authorization"])
    }
    }

    @Test
    fun resolves_movie_to_dash_and_widevine() { runBlocking {
        val source = provider("""{"accessToken":"access-tok"}""", bridge())
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/max.mpd", source.streamUrl)
        assertEquals("https://lic.example/wv", source.drm?.licenseUrl)
        assertEquals("Bearer access-tok", source.headers["Authorization"])
    }
    }

    @Test
    fun sha256_and_hmac_match_known_vectors() { runBlocking {
        // Reaches the plugin's pure-JS SHA-256/HMAC by overriding resolve()
        // in a test-only suffix appended to the shipped source.
        val probe = """
            function resolve(a) {
                function hx(b) { var s = ""; for (var i = 0; i < b.length; i++) { var h = b[i].toString(16); s += (h.length < 2 ? "0" : "") + h; } return s; }
                var k1 = new Uint8Array(20); for (var i = 0; i < 20; i++) k1[i] = 0x0b;
                var kLong = new Uint8Array(131); for (var j = 0; j < 131; j++) kLong[j] = 0xaa;
                return JSON.stringify({
                    empty: hx(sha256bytes(utf8(""))),
                    abc: hx(sha256bytes(utf8("abc"))),
                    c1: hx(hmacSha256(k1, utf8("Hi There"))),
                    c2: hx(hmacSha256(utf8("Jefe"), utf8("what do ya want for nothing?"))),
                    c6: hx(hmacSha256(kLong, utf8("Test Using Larger Than Block-Size Key - Hash Key First"))),
                    nopad: hexNoPad(new Uint8Array([0, 0, 1, 255])),
                    zero: hexNoPad(new Uint8Array([0, 0]))
                });
            }
        """.trimIndent()
        val stub = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult = FetchResult(status = 200, bytes = "{}".toByteArray())
        }
        val engine = JsPluginEngine(JsPluginManifest.parse(pluginSource() + "\n" + probe), stub)
        val out = engine.resolve("{}")
        assertTrue(out.contains(""""empty":"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855""""), out)
        assertTrue(out.contains(""""abc":"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad""""), out)
        // RFC 4231 HMAC-SHA-256 cases 1, 2 and 6 (case 6 exercises key > block size).
        assertTrue(out.contains(""""c1":"b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7""""), out)
        assertTrue(out.contains(""""c2":"5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843""""), out)
        assertTrue(out.contains(""""c6":"60e431591ee0b67f0d8a26aacbf5b77f8e0bc6213728c5140546040f0ee37f54""""), out)
        // BigInteger hex: leading zero bytes are stripped, all-zero is "0".
        assertTrue(out.contains(""""nopad":"1ff""""), out)
        assertTrue(out.contains(""""zero":"0""""), out)
    }
    }

    @Test
    fun resolves_series_episode_through_collection() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "search/result" in url ->
                        """{"target":{"items":[{"id":"pi-1","show":{"id":"show-1","name":"Space Show","showType":"series"}}]}}"""
                    "content/videos" in url ->
                        """{"id":"show-1","videoType":"series"}"""
                    "/cms/collections/" in url ->
                        """{"items":[{"id":"ci-1","video":{"id":"ep-9","name":"The Episode","episodeNumber":3,"season":{"seasonNumber":2},"edit":{"id":"edit-9"}}}],"collectionMeta":{"pagination":{"itemsCurrentPage":1,"itemsTotalPages":1,"itemsTotalResults":1}}}"""
                    "playbackInfo" in url ->
                        """{"manifest":[{"url":"https://cdn.example/max.m3u8","format":"hls"},{"url":"https://cdn.example/max.mpd","format":"dash"}],"drm":{"drmEnabled":false,"schemes":{"widevine":{"licenseUrl":null}}}}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val source = provider("""{"accessToken":"access-tok"}""", b)
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        // The DASH entry wins over the earlier HLS entry; clear stream has no DRM.
        assertEquals("https://cdn.example/max.mpd", source.streamUrl)
        assertEquals(null, source.drm)
    }
    }

    @Test
    fun refreshes_once_on_401_then_retries() { runBlocking {
        var searchCalls = 0
        var refreshCalls = 0
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "refreshToken/exchange" in url -> {
                        refreshCalls++
                        """{"data":{"attributes":{"token":"new-access"}},"included":[{"attributes":{"token":"new-refresh"}}]}"""
                    }
                    "search/result" in url -> {
                        searchCalls++
                        if (searchCalls == 1) {
                            return FetchResult(
                                status = 401,
                                bytes = """{"errors":[{"code":"unauthorized","detail":"expired"}]}""".toByteArray(),
                            )
                        }
                        """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}"""
                    }
                    "playbackInfo" in url ->
                        """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":false}}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val source = provider("""{"accessToken":"old-access","refreshToken":"refresh-tok"}""", b)
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/max.mpd", source.streamUrl)
        assertEquals(1, refreshCalls)
        assertEquals(2, searchCalls)
        assertEquals("Bearer new-access", source.headers["Authorization"])
    }
    }

    @Test
    fun playback_sends_pixel_class_capabilities() { runBlocking {
        var playBody = ""
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "search/result" in url -> """{"data":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}"""
                    "playbackInfo" in url -> { playBody = body?.decodeToString() ?: ""; """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":false}}""" }
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        provider("""{"accessToken":"access-tok"}""", b).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertTrue(playBody.contains("\"codec\":\"h264\""), playBody)
        assertTrue(playBody.contains("\"codec\":\"h265\""), playBody)
        assertTrue(playBody.contains("\"codec\":\"aac\""), playBody)
        // No CDM bridge in this provider: no Widevine level is claimed
        // at all (never a fabricated L1); see the named test below.
        assertTrue(!playBody.contains("maxSecurityLevel"), playBody)
        assertTrue(playBody.contains("\"colorGamuts\":[\"standard\"]"), playBody)
        assertTrue(playBody.contains("\"hdrFormats\":[\"hdr10\",\"hlg\"]"), playBody)
        assertTrue(!playBody.contains("avc1") && !playBody.contains("BT709"), playBody)
    } }

    @Test
    fun capabilities_use_host_widevine_security_level() { runBlocking {
        var playBody = ""
        var closedSession: ByteArray? = null
        val crypto = object : WidevineCrypto {
            override fun provideKeyResponse(sessionId: ByteArray, keyResponse: ByteArray) = Unit
            override fun encrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, plain: ByteArray) = plain
            override fun decrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, cipher: ByteArray) = cipher
            override fun sign(sessionId: ByteArray, keyId: ByteArray, data: ByteArray) = data
            override fun verify(sessionId: ByteArray, keyId: ByteArray, data: ByteArray, signature: ByteArray) = true
            override fun closeSession(sessionId: ByteArray) { closedSession = sessionId }
        }
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "search/result" in url -> """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}"""
                    "playbackInfo" in url -> { playBody = body?.decodeToString() ?: ""; """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":false}}""" }
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        provider(
            """{"accessToken":"access-tok"}""", b,
            widevineKeyRequest = { """{"keyRequest":"AA==","provisionRequest":"AA==","duid":"AA==","sessionId":"AQID","securityLevel":"L3"}""" },
            widevineCrypto = crypto,
        ).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        // Only the CDM-reported level is claimed, and the CDM session
        // the bridge opened is closed again.
        assertTrue(playBody.contains("\"maxSecurityLevel\":\"L3\""), playBody)
        assertEquals(listOf<Byte>(1, 2, 3), closedSession?.toList())
    } }

    @Test
    fun playback_omits_widevine_level_when_bridge_unavailable() { runBlocking {
        // M3 named behaviour: with no host CDM bridge the plugin omits
        // maxSecurityLevel entirely instead of fabricating "L1".
        var playBody = ""
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "search/result" in url -> """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}"""
                    "playbackInfo" in url -> { playBody = body?.decodeToString() ?: ""; """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash","type":"dash","bitstreamType":"dash"},"drm":{"drmEnabled":false}}""" }
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        provider("""{"accessToken":"access-tok"}""", b).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertTrue(playBody.contains("\"drmKeySystem\":\"widevine\""), playBody)
        assertTrue(!playBody.contains("maxSecurityLevel"), playBody)
        assertTrue(!playBody.contains("\"L1\""), playBody)
    } }

    @Test
    fun playback_reads_nested_fallback_manifest_when_primary_empty() { runBlocking {
        // GPS-shaped PlaybackInfoResponse: single Manifests object plus
        // a nested fallback PlaybackInfoResponse of the same shape.
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "search/result" in url -> """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}"""
                    "playbackInfo" in url ->
                        """{"manifest":{"url":"","format":"","type":"","bitstreamType":""},"cdn":{},"videos":[],"fallback":{"manifest":{"url":"https://cdn.example/fallback.mpd","format":"dash","type":"dash","bitstreamType":"dash"},"cdn":{},"videos":[]},"drm":{"drmEnabled":false}}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val source = provider("""{"accessToken":"access-tok"}""", b).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/fallback.mpd", source.streamUrl)
    } }

    @Test
    fun playback_prefers_mpd_path_and_names_format_when_no_dash() { runBlocking {
        // An unlabelled .mpd path is playable-shaped (the host MIME-pins
        // the suffix) and wins over an extensionless HLS entry.
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "search/result" in url -> """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}"""
                    "playbackInfo" in url ->
                        """{"manifest":[{"url":"https://cdn.example/stream","format":"hls","type":"hls"},{"url":"https://cdn.example/movie.mpd?token=1","format":"","type":""}],"drm":{"drmEnabled":false}}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val source = provider("""{"accessToken":"access-tok"}""", b).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/movie.mpd?token=1", source.streamUrl)

        // Nothing playable-shaped: the error names the chosen format
        // instead of silently returning an unusable URL.
        val hlsOnly = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "search/result" in url -> """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}"""
                    "playbackInfo" in url ->
                        """{"manifest":{"url":"https://cdn.example/stream","format":"hls","type":"hls","bitstreamType":"hls"},"drm":{"drmEnabled":false}}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"accessToken":"access-tok"}""", hlsOnly).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("no playable DASH"), failure.message)
        assertTrue(failure.message!!.contains("hls"), failure.message)
    } }

    @Test
    fun resolve_persists_application_session_id_in_session() { runBlocking {
        var playBody = ""
        val saves = mutableListOf<Map<String, String>>()
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "search/result" in url -> """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}"""
                    "playbackInfo" in url -> { playBody = body?.decodeToString() ?: ""; """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":false}}""" }
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val p = JsStreamProvider(
            manifest = JsPluginManifest.parse(pluginSource()),
            displayName = "Max",
            configJson = """{"accessToken":"access-tok"}""",
            network = b,
            titleFor = { _, _ -> "Space Show" to 2024 },
            onSaveConfig = { saves += it },
        )
        p.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        val savedId = saves.mapNotNull { it["applicationSessionId"] }.single { it.isNotEmpty() }
        // The persisted id is the very id the playback request used, so
        // the next resolve reuses it instead of minting a new one.
        assertTrue(playBody.contains("\"applicationSessionId\":\"$savedId\""), playBody)
    } }

    @Test
    fun refresh_reads_case_variant_revoke_header() { runBlocking {
        var searchCalls = 0
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                when {
                    "refreshToken/exchange" in url -> return FetchResult(status = 200, bytes = "{}".toByteArray(), headers = mapOf("X-WBD-Refresh" to listOf("revoke-user")))
                    "search/result" in url -> { searchCalls++; return FetchResult(status = 401, bytes = """{"errors":[{"code":"unauthorized"}]}""".toByteArray()) }
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"accessToken":"old","refreshToken":"refresh-tok"}""", b).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("revoked"), failure.message)
        assertEquals(1, searchCalls)
    } }

    @Test
    fun expired_access_token_refreshes_proactively() { runBlocking {
        fun b64url(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        val expired = "h." + b64url("""{"exp":1}""") + ".s"
        var refreshCalls = 0
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "refreshToken/exchange" in url -> { refreshCalls++; """{"data":{"attributes":{"token":"new-access"}},"included":[{"attributes":{"token":"new-refresh"}}]}""" }
                    "search/result" in url -> """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}"""
                    "playbackInfo" in url -> """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":false}}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val source = provider("{\"accessToken\":\"$expired\",\"refreshToken\":\"refresh-tok\"}", b).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals(1, refreshCalls)
        assertEquals("Bearer new-access", source.headers["Authorization"])
    } }

    @Test
    fun refresh_signal_on_200_revokes_session() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult = when {
                "search/result" in url -> FetchResult(status = 200, bytes = """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}""".toByteArray(), headers = mapOf("x-wbd-refresh" to listOf("consents, revoke-user")))
                else -> FetchResult(status = 404, bytes = ByteArray(0))
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"accessToken":"access-tok","refreshToken":"refresh-tok"}""", b).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("revoked"), failure.message)
    } }

    @Test
    fun resolves_episode_from_second_collection_of_show() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "search/result" in url ->
                        """{"target":{"items":[{"id":"pi-1","show":{"id":"show-1","name":"Space Show","showType":"series","routes":[{"id":"r-1","items":[{"collection":{"id":"col-1"}},{"collection":{"id":"col-2"}}]}]}}]}}"""
                    "content/videos" in url -> """{"id":"show-1","videoType":"series"}"""
                    "/cms/collections/col-1" in url ->
                        """{"items":[{"id":"ci-1","video":{"id":"ep-2","name":"Other","episodeNumber":2,"season":{"seasonNumber":2}}}],"collectionMeta":{"pagination":{"itemsCurrentPage":1,"itemsTotalPages":1}}}"""
                    "/cms/collections/col-2" in url ->
                        """{"items":[{"id":"ci-2","video":{"id":"ep-9","name":"The Episode","episodeNumber":3,"season":{"seasonNumber":2},"edit":{"id":"edit-9"}}}],"collectionMeta":{"pagination":{"itemsCurrentPage":1,"itemsTotalPages":1}}}"""
                    "playbackInfo" in url ->
                        """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":false}}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val source = provider("""{"accessToken":"access-tok"}""", b)
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("https://cdn.example/max.mpd", source.streamUrl)
        assertEquals("The Episode", source.title)
    } }

    @Test
    fun pin_locked_selected_profile_names_selected_profile() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "feature-flags/decisions" in url -> """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}}}"""
                    "/login" in url && "v2_token" !in url -> """{"data":{"attributes":{"token":"gi-tok"}}}"""
                    "v2_token" in url && headers["Authorization"] == "Bearer gi-tok" ->
                        """{"data":{"attributes":{"token":"access-tok"}},"included":[{"attributes":{"token":"refresh-tok"}}]}"""
                    "v2_token" in url -> """{"data":{"attributes":{"token":"anon-tok"}}}"""
                    "profiles/selected" in url -> """{"id":"prof-9","profileName":"Locked","pinRestricted":true}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"username":"viewer@example.com","password":"secret"}""", b).login()
        }
        assertTrue(failure.message!!.contains("selected profile is PIN-locked"), failure.message)
        assertTrue(!failure.message!!.contains("default profile"), failure.message)
    } }

    @Test
    fun resolves_season_zero_special_and_flat_pagination() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "search/result" in url ->
                        """{"data":{"items":[{"show":{"id":"show-1","name":"Space Show","showType":"series","seasons":[{"id":"col-s0","seasonNumber":0}]}}]}}"""
                    "content/videos" in url -> """{"id":"show-1","videoType":"series"}"""
                    "/cms/collections/" in url ->
                        """{"data":[{"video":{"id":"special-1","name":"The Special","videoType":"EPISODE","episodeNumber":1,"season":{"seasonNumber":0},"edit":{"id":"edit-s"}}}],"collectionMeta":{"itemsCurrentPage":1,"itemsTotalPages":1}}"""
                    "playbackInfo" in url -> """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":false}}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val source = provider("""{"accessToken":"access-tok"}""", b)
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 0, episode = 1)
        assertEquals("The Special", source.title)
    } }

    @Test
    fun unnumbered_episodes_match_by_collection_order() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "search/result" in url ->
                        """{"target":{"items":[{"show":{"id":"show-1","name":"Space Show","showType":"series"}}]}}"""
                    "content/videos" in url -> """{"id":"show-1"}"""
                    "/cms/collections/" in url ->
                        """{"items":[{"video":{"id":"e1","name":"First","videoType":"EPISODE","season":{"seasonNumber":2}}},{"video":{"id":"e2","name":"Second","videoType":"EPISODE","season":{"seasonNumber":2}}},{"video":{"id":"t1","name":"Trailer Ep","videoType":"TRAILER","episodeNumber":2,"season":{"seasonNumber":2}}}],"collectionMeta":{"itemsCurrentPage":1,"itemsTotalPages":1}}"""
                    "playbackInfo" in url -> """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":false}}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val source = provider("""{"accessToken":"access-tok"}""", b)
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 2)
        assertEquals("Second", source.title)
    } }

    @Test
    fun lying_pagination_is_capped() { runBlocking {
        var collectionCalls = 0
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "search/result" in url ->
                        """{"target":{"items":[{"show":{"id":"show-1","name":"Space Show","showType":"series"}}]}}"""
                    "content/videos" in url -> """{"id":"show-1"}"""
                    "/cms/collections/" in url -> {
                        collectionCalls++
                        """{"items":[{"video":{"id":"ep-$collectionCalls","name":"Ep $collectionCalls","videoType":"EPISODE","episodeNumber":9,"season":{"seasonNumber":9}}}],"collectionMeta":{"itemsCurrentPage":1,"itemsTotalPages":999}}"""
                    }
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"accessToken":"access-tok"}""", b)
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("no match for S2E3"), failure.message)
        assertTrue(collectionCalls <= 40, "collectionCalls=$collectionCalls")
    } }

    @Test
    fun search_prefers_year_matched_remake_and_series_kind() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "search/result" in url ->
                        """{"target":{"items":[{"id":"old-movie","name":"Space Show","videoType":"MOVIE","firstAvailableDate":"1999-01-01"},{"show":{"id":"show-2024","name":"Space Show","showType":"series","premiereDate":"2024-05-01"}},{"id":"new-movie","name":"Space Show","videoType":"MOVIE","firstAvailableDate":"2024-02-01"}]}}"""
                    "content/videos" in url -> """{"id":"show-2024"}"""
                    "/cms/collections/" in url ->
                        """{"items":[{"video":{"id":"ep-1","name":"Pilot","videoType":"EPISODE","episodeNumber":1,"season":{"seasonNumber":1}}}],"collectionMeta":{"itemsCurrentPage":1,"itemsTotalPages":1}}"""
                    "playbackInfo" in url -> {
                        val text = body?.decodeToString() ?: ""
                        assertTrue(text.contains("show-2024") || text.contains("ep-1"), text)
                        """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":false}}"""
                    }
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        // Test provider's catalog year is 2024: series kind + year both win
        // over the exact-title movies.
        val source = provider("""{"accessToken":"access-tok"}""", b)
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 1, episode = 1)
        assertEquals("Pilot", source.title)
    } }

    @Test
    fun movie_search_uses_year_to_pick_remake() { runBlocking {
        var playBody = ""
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "search/result" in url ->
                        """{"target":{"items":[{"id":"movie-1999","name":"Space Show","videoType":"MOVIE","airDate":"1999-06-01"},{"id":"movie-2024","name":"Space Show","videoType":"MOVIE","airDate":"2024-06-01"}]}}"""
                    "playbackInfo" in url -> { playBody = body?.decodeToString() ?: ""; """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":false}}""" }
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        provider("""{"accessToken":"access-tok"}""", b).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertTrue(playBody.contains("\"programId\":\"movie-2024\""), playBody)
    } }

    @Test
    fun movie_search_rejects_trailer_and_partial_series() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "search/result" in url ->
                        """{"target":{"items":[{"id":"trailer-1","name":"Space Show","videoType":"TRAILER"},{"show":{"id":"show-1","name":"Space Show Returns","showType":"series"}}]}}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"accessToken":"access-tok"}""", b).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("no match for 'Space Show'"), failure.message)
    } }

    @Test
    fun malformed_search_bodies_are_named_errors() { runBlocking {
        val cases = listOf(
            Triple(200, "null", "unexpected response shape"),
            Triple(200, "[]", "unexpected response shape"),
            Triple(200, "{not json", "invalid JSON response"),
            Triple(500, "<html>upstream exploded</html>", "upstream exploded"),
        )
        for ((status, payload, expect) in cases) {
            val b = object : NetworkBridge {
                override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult =
                    if ("search/result" in url) FetchResult(status = status, bytes = payload.toByteArray())
                    else FetchResult(status = 404, bytes = ByteArray(0))
            }
            val failure = assertFailsWith<IllegalStateException> {
                provider("""{"accessToken":"access-tok"}""", b).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
            }
            assertTrue(failure.message!!.contains(expect), failure.message)
            assertTrue(!failure.message!!.contains("TypeError"), failure.message!!)
        }
    } }

    @Test
    fun token_exchange_without_included_has_no_refresh() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "feature-flags/decisions" in url -> """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}}}"""
                    "/login" in url && "v2_token" !in url -> """{"data":{"attributes":{"token":"gi-tok"}}}"""
                    "v2_token" in url && headers["Authorization"] == "Bearer gi-tok" ->
                        """{"data":{"attributes":{"token":"access-tok"}}}"""
                    "v2_token" in url -> """{"data":{"attributes":{"token":"anon-tok"}}}"""
                    "profiles/selected" in url -> """{"id":"prof-1","isDefault":true}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val session = provider("""{"username":"viewer@example.com","password":"secret"}""", b).login()
        assertEquals("access-tok", session["accessToken"])
        assertEquals("", session["refreshToken"])
    } }

    @Test
    fun search_401_without_refresh_token_is_named_expired_once() { runBlocking {
        var searchCalls = 0
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                if ("search/result" in url) {
                    searchCalls++
                    return FetchResult(status = 401, bytes = """{"errors":[{"code":"unauthorized","detail":"token expired verbatim"}]}""".toByteArray())
                }
                return FetchResult(status = 404, bytes = ByteArray(0))
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"accessToken":"old-access"}""", b).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("session expired"), failure.message)
        assertTrue(failure.message!!.contains("token expired verbatim"), failure.message)
        assertEquals(1, searchCalls)
    } }

    @Test
    fun second_401_in_same_resolve_does_not_refresh_again() { runBlocking {
        var refreshCalls = 0
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "refreshToken/exchange" in url -> {
                        refreshCalls++
                        """{"data":{"attributes":{"token":"new-access"}},"included":[{"attributes":{"token":"new-refresh"}}]}"""
                    }
                    "search/result" in url -> {
                        if (headers["Authorization"] != "Bearer new-access") {
                            return FetchResult(status = 401, bytes = """{"errors":[{"detail":"expired"}]}""".toByteArray())
                        }
                        """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}"""
                    }
                    "playbackInfo" in url ->
                        return FetchResult(status = 401, bytes = """{"errors":[{"detail":"playback token rejected"}]}""".toByteArray())
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"accessToken":"old-access","refreshToken":"refresh-tok"}""", b).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("session expired"), failure.message)
        assertEquals(1, refreshCalls)
    } }

    @Test
    fun labs_401_mints_fresh_anon_and_retries_once() { runBlocking {
        var anonCalls = 0
        var labsCalls = 0
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "feature-flags/decisions" in url -> {
                        labsCalls++
                        if (labsCalls == 1) return FetchResult(status = 401, bytes = """{"errors":[{"detail":"anon expired"}]}""".toByteArray())
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}}}"""
                    }
                    "/login" in url && "v2_token" !in url -> """{"data":{"attributes":{"token":"gi-tok"}}}"""
                    "v2_token" in url && headers["Authorization"] == "Bearer gi-tok" ->
                        """{"data":{"attributes":{"token":"access-tok"}},"included":[{"attributes":{"token":"refresh-tok"}}]}"""
                    "v2_token" in url -> { anonCalls++; """{"data":{"attributes":{"token":"anon-$anonCalls"}}}""" }
                    "profiles/selected" in url -> """{"id":"prof-1","isDefault":true}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val session = provider("""{"username":"viewer@example.com","password":"secret"}""", b).login()
        assertEquals("access-tok", session["accessToken"])
        assertEquals(2, labsCalls)
        assertEquals(2, anonCalls)
    } }

    @Test
    fun profile_switch_failure_does_not_claim_profile() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "feature-flags/decisions" in url -> """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}}}"""
                    "/login" in url && "v2_token" !in url -> """{"data":{"attributes":{"token":"gi-tok"}}}"""
                    "v2_token" in url && headers["Authorization"] == "Bearer gi-tok" ->
                        """{"data":{"attributes":{"token":"access-tok"}},"included":[{"attributes":{"token":"refresh-tok"}}]}"""
                    "v2_token" in url -> """{"data":{"attributes":{"token":"anon-tok"}}}"""
                    "profiles/selected" in url -> return FetchResult(status = 404, bytes = ByteArray(0))
                    "switchProfile" in url ->
                        return FetchResult(status = 500, bytes = """{"errors":[{"detail":"switch exploded"}]}""".toByteArray())
                    "profiles" in url -> """{"userId":"user-1","profiles":[{"id":"prof-2","isDefault":true}]}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val session = provider("""{"username":"viewer@example.com","password":"secret"}""", b).login()
        assertEquals(null, session["profileId"])
    } }

    @Test
    fun profile_without_user_id_does_not_claim_profile() { runBlocking {
        // The profile list carries no user id (and the opaque access
        // token yields no subject claim), so switchProfile cannot be
        // issued: login must not persist the default profile's id as
        // if it were the server-side selected profile.
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "feature-flags/decisions" in url -> """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}}}"""
                    "/login" in url && "v2_token" !in url -> """{"data":{"attributes":{"token":"gi-tok"}}}"""
                    "v2_token" in url && headers["Authorization"] == "Bearer gi-tok" ->
                        """{"data":{"attributes":{"token":"access-tok"}},"included":[{"attributes":{"token":"refresh-tok"}}]}"""
                    "v2_token" in url -> """{"data":{"attributes":{"token":"anon-tok"}}}"""
                    "profiles/selected" in url -> return FetchResult(status = 404, bytes = ByteArray(0))
                    "switchProfile" in url -> error("switch must not be called without a user id")
                    "profiles" in url -> """{"profiles":[{"id":"prof-2","isDefault":true}]}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val session = provider("""{"username":"viewer@example.com","password":"secret"}""", b).login()
        assertEquals(null, session["profileId"])
    } }

    @Test
    fun revoke_on_playback_response_is_named() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult = when {
                "search/result" in url -> FetchResult(status = 200, bytes = """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}""".toByteArray())
                "playbackInfo" in url -> FetchResult(
                    status = 200,
                    bytes = """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":false}}""".toByteArray(),
                    headers = mapOf("x-wbd-refresh" to listOf("revoke-user")),
                )
                else -> FetchResult(status = 404, bytes = ByteArray(0))
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"accessToken":"access-tok","refreshToken":"refresh-tok"}""", b).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("revoked"), failure.message)
    } }

    @Test
    fun bootstrap_refresh_signal_persists_cleared_market() { runBlocking {
        // An x-wbd-refresh: bootstrap response must clear the stored
        // home market durably; an in-memory clear alone is reloaded
        // from the stored config on the next call and never takes
        // effect.
        val saves = mutableListOf<Map<String, String>>()
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult = when {
                "search/result" in url -> FetchResult(
                    status = 200,
                    bytes = """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}""".toByteArray(),
                    headers = mapOf("x-wbd-refresh" to listOf("bootstrap")),
                )
                "playbackInfo" in url -> FetchResult(
                    status = 200,
                    bytes = """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":false}}""".toByteArray(),
                )
                else -> FetchResult(status = 404, bytes = ByteArray(0))
            }
        }
        val p = JsStreamProvider(
            manifest = JsPluginManifest.parse(pluginSource()),
            displayName = "Max",
            configJson = """{"accessToken":"access-tok","homeMarket":"amer","tenant":"beam"}""",
            network = b,
            titleFor = { _, _ -> "Space Show" to 2024 },
            onSaveConfig = { saves += it },
        )
        p.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertTrue(saves.any { it["homeMarket"] == "" && it["tenant"] == "" }, saves.toString())
    } }

    @Test
    fun expired_token_without_refresh_relogs_in_once() { runBlocking {
        fun b64url(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        val expired = "h." + b64url("""{"exp":1}""") + ".s"
        val b = bridge()
        val source = provider(
            """{"username":"viewer@example.com","password":"secret","accessToken":"$expired"}""", b,
        ).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/max.mpd", source.streamUrl)
        assertEquals(1, b.loginUrls.size)
    } }

    @Test
    fun movie_wrapped_as_show_type_movie_resolves_as_movie() { runBlocking {
        var playBody = ""
        val b = object : NetworkBridge {
            override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
                val payload = when {
                    "search/result" in url ->
                        """{"target":{"items":[{"show":{"id":"movie-show-1","name":"Space Show","showType":"movie"}}]}}"""
                    "playbackInfo" in url -> { playBody = body?.decodeToString() ?: ""; """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":false}}""" }
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val source = provider("""{"accessToken":"access-tok"}""", b).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/max.mpd", source.streamUrl)
        assertTrue(playBody.contains("\"programId\":\"movie-show-1\""), playBody)
    } }

    @Test
    fun non_object_config_is_treated_as_empty() { runBlocking {
        val failure = assertFailsWith<IllegalStateException> {
            provider("null", bridge()).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("Sign in to Max"), failure.message)
        assertTrue(!failure.message!!.contains("TypeError"), failure.message!!)
    } }

    @Test
    fun non_string_config_values_are_treated_as_absent() { runBlocking {
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"accessToken":123,"refreshToken":true,"deviceId":{"id":1}}""", bridge())
                .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("Sign in to Max"), failure.message)
        assertTrue(!failure.message!!.contains("TypeError"), failure.message!!)
    } }

    @Test
    fun arkose_challenge_marker_carries_labs_site_key_and_api_domain() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "v2_token" in url ->
                        """{"data":{"attributes":{"anonymous":true,"realm":"bolt","token":"anon-tok"}}}"""
                    "feature-flags/decisions" in url ->
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}},"arkose":{"config":{"apiDomain":"https://a4gds3vfh.hbomax.com/v2","disableArkose":false,"siteKeys":{"loginForm":"site-key-123","createAccountForm":"other-key"},"useArkoseNativeSdk":true}}}"""
                    "/login" in url -> return FetchResult(
                        status = 400,
                        bytes = """{"errors":[{"status":"400","code":"arkose.required","detail":"challenge required"}]}""".toByteArray(),
                    )
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"username":"viewer@example.com","password":"secret"}""", b).login()
        }
        // The host wraps JS errors as "'Max' error: Error: <message>":
        // the plugin message itself is exactly the marker.
        assertTrue(
            failure.message!!.endsWith("""ARKOSE_CHALLENGE {"siteKey":"site-key-123","apiDomain":"https://a4gds3vfh.hbomax.com/v2","blob":"","language":"en-US"}"""),
            failure.message!!,
        )
    }
    }

    @Test
    fun arkose_challenge_marker_carries_fred_blob() { runBlocking {
        val fredUrls = mutableListOf<String>()
        val fredBodies = mutableListOf<String>()
        val fredHeaders = mutableListOf<Map<String, String>>()
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "session-context/headwaiter" in url ->
                        """{"routing":{"homeMarket":"emea","tenant":"beam"}}"""
                    "v2_token" in url ->
                        """{"data":{"attributes":{"anonymous":true,"realm":"bolt","token":"anon-tok"}}}"""
                    "feature-flags/decisions" in url ->
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}},"arkose":{"config":{"apiDomain":"https://a4gds3vfh.hbomax.com/v2","disableArkose":false,"siteKeys":{"loginForm":"site-key-123"}}}}"""
                    "/fred/dx" in url -> {
                        fredUrls += url
                        fredBodies += body?.decodeToString() ?: ""
                        fredHeaders += headers
                        """{"data":{"type":"arkoseDataExchange","attributes":{"blob":"fred-blob-xyz"}}}"""
                    }
                    "/login" in url -> return FetchResult(
                        status = 400,
                        bytes = """{"errors":[{"status":"400","code":"arkose.required","detail":"challenge required"}]}""".toByteArray(),
                    )
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"username":"viewer@example.com","password":"secret"}""", b).login()
        }
        assertTrue(
            failure.message!!.endsWith("""ARKOSE_CHALLENGE {"siteKey":"site-key-123","apiDomain":"https://a4gds3vfh.hbomax.com/v2","blob":"fred-blob-xyz","language":"en-US"}"""),
            failure.message!!,
        )
        // Fred runs on the home-market host from bootstrap, with the
        // anonymous Bolt token and the exact data-exchange body.
        assertEquals("https://default.any-emea.prd.api.discomax.com/fred/dx", fredUrls.single())
        assertEquals(
            """{"data":{"type":"arkoseDataExchange","attributes":{"relativePath":"/login","styleTheme":"dark","phoneNumber":null}}}""",
            fredBodies.single(),
        )
        assertEquals("Bearer anon-tok", fredHeaders.single()["Authorization"])
    }
    }

    @Test
    fun arkose_challenge_marker_fred_failure_still_emits_with_empty_blob() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "v2_token" in url ->
                        """{"data":{"attributes":{"anonymous":true,"realm":"bolt","token":"anon-tok"}}}"""
                    "feature-flags/decisions" in url ->
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}},"arkose":{"config":{"apiDomain":"https://a4gds3vfh.hbomax.com/v2","disableArkose":false,"siteKeys":{"loginForm":"site-key-123"}}}}"""
                    "/fred/dx" in url -> return FetchResult(
                        status = 500,
                        bytes = """{"errors":[{"detail":"fred exploded"}]}""".toByteArray(),
                    )
                    "/login" in url -> return FetchResult(
                        status = 400,
                        bytes = """{"errors":[{"status":"400","code":"arkose.required","detail":"challenge required"}]}""".toByteArray(),
                    )
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"username":"viewer@example.com","password":"secret"}""", b).login()
        }
        assertTrue(
            failure.message!!.endsWith("""ARKOSE_CHALLENGE {"siteKey":"site-key-123","apiDomain":"https://a4gds3vfh.hbomax.com/v2","blob":"","language":"en-US"}"""),
            failure.message!!,
        )
    }
    }

    @Test
    fun login_with_arkose_token_sends_headers_and_does_not_return_token() { runBlocking {
        val b = bridge()
        val session = provider(
            """{"username":"viewer@example.com","password":"secret","arkoseToken":"solved-token-1","arkoseSiteKey":"site-key-123"}""",
            b,
        ).login()
        assertEquals("access-tok", session["accessToken"])
        assertEquals("solved-token-1", b.loginHeaders.single()["X-disco-arkose-token"])
        assertEquals("site-key-123", b.loginHeaders.single()["X-disco-arkose-sitekey"])
        assertFalse(session.containsKey("arkoseToken"), session.toString())
        assertFalse(session.values.any { it == "solved-token-1" }, session.toString())
    }
    }

    @Test
    fun arkose_required_with_supplied_token_is_rejected_or_expired() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "v2_token" in url ->
                        """{"data":{"attributes":{"anonymous":true,"realm":"bolt","token":"anon-tok"}}}"""
                    "feature-flags/decisions" in url ->
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}},"arkose":{"config":{"apiDomain":"https://arkose.example/v2","disableArkose":false,"siteKeys":{"loginForm":"site-key-123"}}}}"""
                    "/login" in url -> return FetchResult(
                        status = 400,
                        bytes = """{"errors":[{"status":"400","code":"arkoseRequired","detail":"challenge required"}]}""".toByteArray(),
                    )
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider(
                """{"username":"viewer@example.com","password":"secret","arkoseToken":"stale-token","arkoseSiteKey":"site-key-123"}""",
                b,
            ).login()
        }
        assertTrue(
            failure.message!!.endsWith("Max sign-in failed: arkose challenge token was rejected or expired — try Sign in again and complete the new challenge"),
            failure.message!!,
        )
    }
    }

    @Test
    fun arkose_with_cached_hmac_keys_still_fetches_labs_arkose_fields() { runBlocking {
        // Regression: keyId/hmacKey persist in the saved session, so a
        // re-sign-in carrying only those cached keys must still run
        // labs for the Arkose fields — otherwise the marker ships a
        // blank siteKey no host dialog can open.
        var labsCalls = 0
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "v2_token" in url ->
                        """{"data":{"attributes":{"anonymous":true,"realm":"bolt","token":"anon-tok"}}}"""
                    "feature-flags/decisions" in url -> {
                        labsCalls++
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}},"arkose":{"config":{"apiDomain":"https://a4gds3vfh.hbomax.com/v2","disableArkose":false,"siteKeys":{"loginForm":"site-key-cached"}}}}"""
                    }
                    "/login" in url -> return FetchResult(
                        status = 400,
                        bytes = """{"errors":[{"status":"400","code":"arkose.required","detail":"challenge required"}]}""".toByteArray(),
                    )
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider(
                """{"username":"viewer@example.com","password":"secret","keyId":"key-1","hmacKey":"c2VjcmV0"}""",
                b,
            ).login()
        }
        assertEquals(1, labsCalls)
        assertTrue(
            failure.message!!.endsWith("""ARKOSE_CHALLENGE {"siteKey":"site-key-cached","apiDomain":"https://a4gds3vfh.hbomax.com/v2","blob":"","language":"en-US"}"""),
            failure.message!!,
        )
    }
    }

    @Test
    fun login_session_and_saves_include_arkose_fields() { runBlocking {
        val saves = mutableListOf<Map<String, String>>()
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "v2_token" in url && headers["Authorization"] == "Bearer gi-tok" ->
                        """{"data":{"attributes":{"token":"access-tok"}},"included":[{"attributes":{"token":"refresh-tok"}}]}"""
                    "v2_token" in url ->
                        """{"data":{"attributes":{"anonymous":true,"realm":"bolt","token":"anon-tok"}}}"""
                    "feature-flags/decisions" in url ->
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}},"arkose":{"config":{"apiDomain":"https://a4gds3vfh.hbomax.com/v2","disableArkose":false,"siteKeys":{"loginForm":"site-key-persist"}}}}"""
                    "/login" in url && "v2_token" !in url ->
                        """{"data":{"attributes":{"token":"gi-tok"}}}"""
                    "profiles/selected" in url -> """{"id":"prof-1","isDefault":true}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val p = JsStreamProvider(
            manifest = JsPluginManifest.parse(pluginSource()),
            displayName = "Max",
            configJson = """{"username":"viewer@example.com","password":"secret"}""",
            network = b,
            titleFor = { _, _ -> "Space Show" to 2024 },
            onSaveConfig = { saves += it },
        )
        val session = p.login()
        assertEquals("site-key-persist", session["arkoseSiteKey"])
        assertEquals("https://a4gds3vfh.hbomax.com/v2", session["arkoseApiDomain"])
        assertTrue(
            saves.any { it["arkoseSiteKey"] == "site-key-persist" && it["arkoseApiDomain"] == "https://a4gds3vfh.hbomax.com/v2" },
            saves.toString(),
        )
    }
    }

    @Test
    fun pin_failure_after_token_exchange_saves_no_access_token() { runBlocking {
        // D4: tokens are assigned before ensureProfile, and the profile
        // reply's session-state header would trigger a mid-call save.
        // A PIN-locked fatal failure must leave no saved access token.
        val saves = mutableListOf<Map<String, String>>()
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "v2_token" in url && headers["Authorization"] == "Bearer gi-tok" ->
                        """{"data":{"attributes":{"token":"access-tok"}},"included":[{"attributes":{"token":"refresh-tok"}}]}"""
                    "v2_token" in url ->
                        """{"data":{"attributes":{"anonymous":true,"realm":"bolt","token":"anon-tok"}}}"""
                    "feature-flags/decisions" in url ->
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}}}"""
                    "/login" in url && "v2_token" !in url ->
                        """{"data":{"attributes":{"token":"gi-tok"}}}"""
                    "profiles/selected" in url -> return FetchResult(
                        status = 200,
                        bytes = """{"id":"prof-9","profileName":"Locked","pinRestricted":true}""".toByteArray(),
                        headers = mapOf("x-wbd-session-state" to listOf("state-profile")),
                    )
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val p = JsStreamProvider(
            manifest = JsPluginManifest.parse(pluginSource()),
            displayName = "Max",
            configJson = """{"username":"viewer@example.com","password":"secret"}""",
            network = b,
            titleFor = { _, _ -> "Space Show" to 2024 },
            onSaveConfig = { saves += it },
        )
        val failure = assertFailsWith<IllegalStateException> { p.login() }
        assertTrue(failure.message!!.contains("PIN-locked"), failure.message)
        assertTrue(saves.none { it["accessToken"] == "access-tok" }, saves.toString())
        assertTrue(saves.isEmpty(), saves.toString())
    }
    }

    @Test
    fun successful_login_flushes_exactly_one_final_save() { runBlocking {
        val saves = mutableListOf<Map<String, String>>()
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "v2_token" in url && headers["Authorization"] == "Bearer gi-tok" ->
                        """{"data":{"attributes":{"token":"access-tok"}},"included":[{"attributes":{"token":"refresh-tok"}}]}"""
                    "v2_token" in url ->
                        """{"data":{"attributes":{"anonymous":true,"realm":"bolt","token":"anon-tok"}}}"""
                    "feature-flags/decisions" in url ->
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}},"arkose":{"config":{"apiDomain":"https://a4gds3vfh.hbomax.com/v2","disableArkose":false,"siteKeys":{"loginForm":"site-key-persist"}}}}"""
                    "/login" in url && "v2_token" !in url ->
                        """{"data":{"attributes":{"token":"gi-tok"}}}"""
                    "profiles/selected" in url -> return FetchResult(
                        status = 200,
                        bytes = """{"id":"prof-1","isDefault":true}""".toByteArray(),
                        headers = mapOf("x-wbd-session-state" to listOf("state-profile")),
                    )
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val p = JsStreamProvider(
            manifest = JsPluginManifest.parse(pluginSource()),
            displayName = "Max",
            configJson = """{"username":"viewer@example.com","password":"secret"}""",
            network = b,
            titleFor = { _, _ -> "Space Show" to 2024 },
            onSaveConfig = { saves += it },
        )
        val session = p.login()
        assertEquals("access-tok", session["accessToken"])
        assertEquals(1, saves.size, saves.toString())
        val save = saves.single()
        assertEquals(session["accessToken"], save["accessToken"])
        assertEquals(session["refreshToken"], save["refreshToken"])
        assertEquals("prof-1", save["profileId"])
        assertEquals(session["arkoseSiteKey"], save["arkoseSiteKey"])
        assertEquals(session["arkoseApiDomain"], save["arkoseApiDomain"])
    }
    }

    @Test
    fun arkose_fred_retry_once_recovers_blob() { runBlocking {
        var fredCalls = 0
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "v2_token" in url ->
                        """{"data":{"attributes":{"anonymous":true,"realm":"bolt","token":"anon-tok"}}}"""
                    "feature-flags/decisions" in url ->
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}},"arkose":{"config":{"apiDomain":"https://a4gds3vfh.hbomax.com/v2","disableArkose":false,"siteKeys":{"loginForm":"site-key-123"}}}}"""
                    "/fred/dx" in url -> {
                        fredCalls++
                        if (fredCalls == 1) return FetchResult(status = 500, bytes = """{"errors":[{"detail":"fred exploded"}]}""".toByteArray())
                        """{"data":{"type":"arkoseDataExchange","attributes":{"blob":"fred-blob-retry"}}}"""
                    }
                    "/login" in url -> return FetchResult(
                        status = 400,
                        bytes = """{"errors":[{"status":"400","code":"arkose.required","detail":"challenge required"}]}""".toByteArray(),
                    )
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"username":"viewer@example.com","password":"secret"}""", b).login()
        }
        assertEquals(2, fredCalls)
        assertTrue(failure.message!!.contains(""""blob":"fred-blob-retry""""), failure.message)
    }
    }

    @Test
    fun arkose_required_is_terminal_error() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "v2_token" in url ->
                        """{"data":{"attributes":{"anonymous":true,"realm":"bolt","token":"anon-tok"}}}"""
                    "feature-flags/decisions" in url ->
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}},"arkose":{"config":{"apiDomain":"https://a4gds3vfh.hbomax.com/v2","disableArkose":false,"siteKeys":{"loginForm":"site-key-terminal"}}}}"""
                    "/login" in url -> return FetchResult(
                        status = 400,
                        bytes = """{"errors":[{"status":"400","code":"arkose.required","detail":"challenge required"}]}""".toByteArray(),
                    )
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"username":"viewer@example.com","password":"secret"}""", b).login()
        }
        // The labs Arkose flag supplies the site key: the marker must
        // never carry a blank site key when labs gave one.
        assertTrue(
            failure.message!!.endsWith("""ARKOSE_CHALLENGE {"siteKey":"site-key-terminal","apiDomain":"https://a4gds3vfh.hbomax.com/v2","blob":"","language":"en-US"}"""),
            failure.message!!,
        )
    }
    }

    // ---- Stateful-bridge journeys (Loop 7): one fake Bolt server whose
    // tokens, HMAC key and profiles evolve across login + many resolves.
    // Providers are rebuilt from the merged store per call, exactly as the
    // host rebuilds them; __usaveconfig merges synchronously into the store.

    private fun journeyJwt(exp: Long, tag: String): String {
        fun enc(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        return enc("""{"alg":"none"}""") + "." + enc("""{"exp":$exp,"sub":"user-1","tag":"$tag"}""") + ".sig"
    }

    private inner class FakeMaxServer : NetworkBridge {
        var anonMintCount = 0
        var loginAttempts = 0
        var loginCount = 0
        var labsCount = 0
        var refreshCount = 0
        var playbackCount = 0
        var hmacKeyId = "key-1"
        var hmacKeyB64 = "c2VjcmV0"
        var profileMode = "main"
        var revokeOnNextSearch = false
        val collectionRequests = mutableListOf<String>()
        val playbackProgramIds = mutableListOf<String>()
        private var pairSeq = 0
        val validRefresh = mutableSetOf<String>()

        fun issuePair(): Pair<String, String> {
            pairSeq++
            val access = journeyJwt(4_102_444_800L, "access-$pairSeq")
            val refresh = "refresh-$pairSeq"
            validRefresh += refresh
            return access to refresh
        }

        override suspend fun fetch(url: String, method: String, headers: Map<String, String>, body: ByteArray?): FetchResult {
            val text = body?.decodeToString() ?: ""
            fun ok(payload: String, respHeaders: Map<String, List<String>> = emptyMap()) =
                FetchResult(status = 200, bytes = payload.toByteArray(), headers = respHeaders)
            fun err(status: Int, payload: String) = FetchResult(status = status, bytes = payload.toByteArray())
            return when {
                "session-context/headwaiter" in url -> ok("""{"routing":{"homeMarket":"amer","tenant":"beam"}}""")
                "feature-flags/decisions" in url -> {
                    labsCount++
                    ok("""{"config-hmac":{"config":{"id":"$hmacKeyId","key":"$hmacKeyB64"}},"arkose":{"config":{"apiDomain":"https://a4gds3vfh.hbomax.com/v2","disableArkose":false,"siteKeys":{"loginForm":"site-key-journey"}}}}""")
                }
                "refreshToken/exchange" in url -> {
                    refreshCount++
                    val refresh = headers["Authorization"]?.removePrefix("Bearer ") ?: ""
                    if (refresh !in validRefresh) return err(401, """{"errors":[{"code":"unauthorized","detail":"refresh rejected"}]}""")
                    val (access, newRefresh) = issuePair()
                    ok("""{"data":{"attributes":{"token":"$access"}},"included":[{"type":"refreshToken","attributes":{"token":"$newRefresh"}}]}""")
                }
                "/login" in url && "v2_token" !in url -> {
                    loginAttempts++
                    val sigKey = headers["x-disco-client-id"]?.substringBefore(":") ?: ""
                    if (sigKey != hmacKeyId) {
                        return err(400, """{"errors":[{"code":"hmac.invalid.signature","detail":"signature invalid"}]}""")
                    }
                    if ("arkose-pw" in text) {
                        return err(400, """{"errors":[{"code":"arkose.required","detail":"challenge required"}]}""")
                    }
                    if ("correct-horse" !in text) {
                        return err(400, """{"errors":[{"code":"invalidPassword","detail":"The password you entered is incorrect"}]}""")
                    }
                    loginCount++
                    ok("""{"data":{"attributes":{"realm":null,"token":"gi-tok-$loginCount"}}}""")
                }
                "v2_token" in url && (headers["Authorization"] ?: "").startsWith("Bearer gi-tok") -> {
                    val (access, refresh) = issuePair()
                    ok("""{"data":{"attributes":{"token":"$access"}},"included":[{"type":"refreshToken","attributes":{"token":"$refresh"}}]}""")
                }
                "v2_token" in url -> {
                    anonMintCount++
                    ok("""{"data":{"attributes":{"token":"${journeyJwt(4_102_444_800L, "anon-$anonMintCount")}"}}}""")
                }
                "profiles/selected" in url -> when (profileMode) {
                    "kids" -> ok("""{"id":"kids-1","profileName":"Kids","isDefault":true,"isDefaultKids":true,"pinRestricted":false}""")
                    "pin" -> ok("""{"id":"pin-1","profileName":"Locked","isDefault":true,"pinRestricted":true}""")
                    else -> ok("""{"id":"prof-1","profileName":"Main","isDefault":true,"pinRestricted":false}""")
                }
                "switchProfile" in url -> ok("""{}""")
                "profiles" in url -> ok("""{"userId":"user-1","profiles":[{"id":"prof-1","isDefault":true,"pinRestricted":false}]}""")
                "search/result" in url -> {
                    val payload = when {
                        "Beta" in url -> """{"target":{"items":[{"show":{"id":"show-beta","name":"Beta Show","showType":"series"}}]}}"""
                        "Alpha" in url -> """{"target":{"items":[{"show":{"id":"show-alpha","name":"Alpha Show","showType":"series"}}]}}"""
                        "Kids" in url -> """{"target":{"items":[{"id":"kids-movie-1","name":"Kids Movie","videoType":"movie","isKidsContent":true,"isFamilyContent":true}]}}"""
                        "Space%20Show" in url || "Space Show" in url ->
                            """{"target":{"items":[{"show":{"id":"show-1","name":"Space Show","showType":"series"}}]}}"""
                        else -> """{"target":{"items":[{"id":"vid-m1","name":"Space Movie","videoType":"movie"}]}}"""
                    }
                    if (revokeOnNextSearch) {
                        revokeOnNextSearch = false
                        return ok(payload, mapOf("x-wbd-refresh" to listOf("revoke-user")))
                    }
                    ok(payload)
                }
                "content/videos" in url -> ok("""{"id":"show-1","videoType":"series"}""")
                "/cms/collections/" in url -> {
                    val colId = url.substringAfter("/cms/collections/").substringBefore("?")
                    collectionRequests += colId
                    val payload = when (colId) {
                        "col-alpha", "show-alpha" ->
                            """{"items":[{"video":{"id":"ep-alpha-1","name":"Alpha Pilot","videoType":"EPISODE","episodeNumber":1,"season":{"seasonNumber":1}}},{"video":{"id":"ep-alpha-2","name":"Alpha Two","videoType":"EPISODE","episodeNumber":2,"season":{"seasonNumber":1}}}],"collectionMeta":{"itemsCurrentPage":1,"itemsTotalPages":1}}"""
                        "col-beta", "show-beta" ->
                            """{"items":[{"video":{"id":"ep-beta-1","name":"Beta Pilot","videoType":"EPISODE","episodeNumber":1,"season":{"seasonNumber":1}}},{"video":{"id":"ep-beta-2","name":"Beta Two","videoType":"EPISODE","episodeNumber":2,"season":{"seasonNumber":1}}}],"collectionMeta":{"itemsCurrentPage":1,"itemsTotalPages":1}}"""
                        else ->
                            """{"items":[{"video":{"id":"ep-9","name":"The Episode","videoType":"EPISODE","episodeNumber":3,"season":{"seasonNumber":2},"edit":{"id":"edit-9"}}}],"collectionMeta":{"itemsCurrentPage":1,"itemsTotalPages":1}}"""
                    }
                    ok(payload)
                }
                "playbackInfo" in url -> {
                    playbackCount++
                    val programId = Regex(""""programId":"([^"]+)"""").find(text)?.groupValues?.get(1) ?: "unknown"
                    playbackProgramIds += programId
                    ok("""{"manifest":{"url":"https://cdn.example/$programId.mpd","format":"dash"},"drm":{"drmEnabled":true,"schemes":{"widevine":{"licenseUrl":"https://lic.example/wv"}}}}""")
                }
                else -> FetchResult(status = 404, bytes = ByteArray(0))
            }
        }
    }

    private fun storeJson(store: Map<String, String>): String =
        store.entries.joinToString(",", "{", "}") { (k, v) -> "\"$k\":\"$v\"" }

    private fun journeyProvider(store: MutableMap<String, String>, server: FakeMaxServer): JsStreamProvider =
        JsStreamProvider(
            manifest = JsPluginManifest.parse(pluginSource()),
            displayName = "Max",
            configJson = storeJson(store),
            network = server,
            titleFor = { id, _ ->
                when (id) {
                    43 -> "Space Show" to 2024
                    77 -> "Kids Movie" to 2024
                    101 -> "Alpha Show" to 2024
                    102 -> "Beta Show" to 2024
                    else -> "Space Movie" to 2024
                }
            },
            onSaveConfig = { updates -> store.putAll(updates) },
        )

    @Test
    fun journey_coldStart_anonReused_expiryRefresh_revoke_relogin() { runBlocking {
        val server = FakeMaxServer()
        // Cold start: credentials only, no stored session material at all.
        val store = mutableMapOf("username" to "viewer@example.com", "password" to "correct-horse")
        val session = journeyProvider(store, server).login()
        store.putAll(session)
        assertEquals(1, server.anonMintCount)
        assertEquals(1, server.loginCount)

        val movie = journeyProvider(store, server).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/vid-m1.mpd", movie.streamUrl)
        val episode = journeyProvider(store, server).resolve(tmdbId = 43, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("The Episode", episode.title)
        // Anon token minted once and reused across login + 2 resolves.
        assertEquals(1, server.anonMintCount)
        assertEquals(1, server.loginCount)
        assertEquals(0, server.refreshCount)

        // Access token expires: refresh (not a full login) restores playback.
        store["accessToken"] = journeyJwt(1L, "expired-access")
        val afterExpiry = journeyProvider(store, server).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/vid-m1.mpd", afterExpiry.streamUrl)
        assertEquals(1, server.refreshCount)
        assertEquals(1, server.loginCount)
        assertEquals(1, server.anonMintCount)

        // revoke-user on a response clears the session; it is not a refresh.
        server.revokeOnNextSearch = true
        val revoked = assertFailsWith<IllegalStateException> {
            journeyProvider(store, server).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(revoked.message!!.contains("revoked"), revoked.message)
        assertEquals("", store["accessToken"])
        assertEquals("", store["refreshToken"])
        assertEquals(1, server.loginCount)

        // Next resolve re-logs in exactly once and plays again.
        val relogged = journeyProvider(store, server).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/vid-m1.mpd", relogged.streamUrl)
        assertEquals(2, server.loginCount)
        assertEquals(1, server.refreshCount)
        assertEquals(1, server.anonMintCount)
    }
    }

    @Test
    fun journey_kidsProfile_resolves_and_pinProfile_namedError() { runBlocking {
        val kidsServer = FakeMaxServer().apply { profileMode = "kids" }
        val kidsStore = mutableMapOf("username" to "viewer@example.com", "password" to "correct-horse")
        val kidsSession = journeyProvider(kidsStore, kidsServer).login()
        kidsStore.putAll(kidsSession)
        assertEquals("kids-1", kidsStore["profileId"])
        // Server gating decides the catalogue: a kids title still resolves,
        // the plugin must not filter on isKidsContent/isFamilyContent.
        val kidsMovie = journeyProvider(kidsStore, kidsServer).resolve(tmdbId = 77, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/kids-movie-1.mpd", kidsMovie.streamUrl)

        val pinServer = FakeMaxServer().apply { profileMode = "pin" }
        val pinStore = mutableMapOf("username" to "viewer@example.com", "password" to "correct-horse")
        val failure = assertFailsWith<IllegalStateException> {
            journeyProvider(pinStore, pinServer).login()
        }
        assertTrue(failure.message!!.contains("PIN-locked"), failure.message)
        assertEquals(0, pinServer.playbackCount)
        assertEquals(1, pinServer.loginCount)
    }
    }

    @Test
    fun journey_wrongPassword_distinctErrors_and_hmacRotationRetry() { runBlocking {
        val arkoseServer = FakeMaxServer()
        val arkoseFailure = assertFailsWith<IllegalStateException> {
            journeyProvider(mutableMapOf("username" to "viewer@example.com", "password" to "arkose-pw"), arkoseServer).login()
        }
        assertTrue(arkoseFailure.message!!.contains("ARKOSE_CHALLENGE "), arkoseFailure.message)

        val badPwServer = FakeMaxServer()
        val badPwFailure = assertFailsWith<IllegalStateException> {
            journeyProvider(mutableMapOf("username" to "viewer@example.com", "password" to "wrong-pw"), badPwServer).login()
        }
        assertTrue(badPwFailure.message!!.contains("invalidPassword"), badPwFailure.message)
        assertFalse(badPwFailure.message!!.contains("arkose"), badPwFailure.message)
        assertTrue(arkoseFailure.message != badPwFailure.message)

        // Key rotation: stale cached key fails hmac once, labs refresh + retry succeeds.
        // Arkose fields are cached here so doLogin does not fetch labs
        // up front (that fetch would refresh the key before attempt one).
        val rotateServer = FakeMaxServer().apply { hmacKeyId = "key-2" }
        val staleStore = mutableMapOf(
            "username" to "viewer@example.com", "password" to "correct-horse",
            "keyId" to "key-1", "hmacKey" to "c2VjcmV0",
            "arkoseSiteKey" to "site-key-cached", "arkoseApiDomain" to "https://arkose.example/v2",
        )
        val session = journeyProvider(staleStore, rotateServer).login()
        staleStore.putAll(session)
        assertEquals("access", session["accessToken"]?.let { "access" })
        assertEquals(1, rotateServer.labsCount)
        assertEquals(2, rotateServer.loginAttempts)
        assertEquals(1, rotateServer.loginCount)
    }
    }

    @Test
    fun journey_multiTitle_sharesSession_withoutCollectionLeakage() { runBlocking {
        val server = FakeMaxServer()
        val store = mutableMapOf("username" to "viewer@example.com", "password" to "correct-horse")
        store.putAll(journeyProvider(store, server).login())

        val alpha = journeyProvider(store, server).resolve(tmdbId = 101, mediaType = MediaType.TV, season = 1, episode = 1)
        val alphaCollections = server.collectionRequests.toList()
        val beta = journeyProvider(store, server).resolve(tmdbId = 102, mediaType = MediaType.TV, season = 1, episode = 2)
        val betaCollections = server.collectionRequests.drop(alphaCollections.size)
        assertEquals("Alpha Pilot", alpha.title)
        assertEquals("https://cdn.example/ep-alpha-1.mpd", alpha.streamUrl)
        assertEquals("Beta Two", beta.title)
        assertEquals("https://cdn.example/ep-beta-2.mpd", beta.streamUrl)
        assertEquals(listOf("ep-alpha-1", "ep-beta-2"), server.playbackProgramIds)
        // Shared session: one login, one anon mint for both titles.
        assertEquals(1, server.loginCount)
        assertEquals(1, server.anonMintCount)
        // No cross-title leakage: Beta playback never used an Alpha episode.
        assertFalse(server.playbackProgramIds.any { it.startsWith("ep-alpha") && it != "ep-alpha-1" }, server.playbackProgramIds.toString())
        assertTrue(betaCollections.isNotEmpty() && betaCollections.none { it.contains("alpha") }, betaCollections.toString())
        assertTrue(alphaCollections.none { it.contains("beta") }, alphaCollections.toString())
    }
    }

    @Test
    fun probe_with_credentials_signs_in_and_searches_only() { runBlocking {
        val result = provider("""{"username":"viewer@example.com","password":"secret"}""", bridge()).probe()
        assertTrue(result.ok, result.detail)
        assertEquals("search", result.stage)
    }
    }


    @Test
    fun arkose_disabled_from_labs_persists_across_calls() { runBlocking {
        // arkoseDisabled is learned from labs on the first call; it must
        // survive in the saved config so a later call (HMAC cached, labs
        // not refetched) takes the same disabled branch.
        val store = mutableMapOf("username" to "viewer@example.com", "password" to "secret")
        var labsCalls = 0
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "v2_token" in url ->
                        """{"data":{"attributes":{"token":"anon-tok"}}}"""
                    "feature-flags/decisions" in url -> {
                        labsCalls++
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}},"arkose":{"config":{"apiDomain":"https://arkose.example/v2","disableArkose":true,"siteKeys":{"loginForm":"site-key-123"}}}}"""
                    }
                    "/login" in url -> return FetchResult(
                        status = 400,
                        bytes = """{"errors":[{"code":"arkoseRequired","detail":"challenge required"}]}""".toByteArray(),
                    )
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        fun storeProvider() = JsStreamProvider(
            manifest = JsPluginManifest.parse(pluginSource()),
            displayName = "Max",
            configJson = storeJson(store),
            network = b,
            titleFor = { _, _ -> "Space Show" to 2024 },
            onSaveConfig = { updates -> store.putAll(updates) },
        )
        val first = assertFailsWith<IllegalStateException> { storeProvider().login() }
        assertTrue(first.message!!.contains("Max asked for a security challenge this plugin cannot complete"), first.message!!)
        assertEquals("true", store["arkoseDisabled"])
        assertEquals(1, labsCalls)

        val second = assertFailsWith<IllegalStateException> { storeProvider().login() }
        assertTrue(second.message!!.contains("Max asked for a security challenge this plugin cannot complete"), second.message!!)
        assertFalse(second.message!!.contains("ARKOSE_CHALLENGE"), second.message!!)
        // HMAC + disabled flag came from the persisted config: no new labs call.
        assertEquals(1, labsCalls)
    }
    }

    @Test
    fun arkose_required_with_cached_hmac_and_no_site_key_is_named_error() { runBlocking {
        // Cached-config path: keyId/hmacKey are already stored, so labs is
        // not refetched; with no persisted site key the challenge must
        // still fail by name, never as a blank-field marker.
        var labsCalls = 0
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "session-context/headwaiter" in url ->
                        """{"routing":{"homeMarket":"amer","tenant":"beam"}}"""
                    "v2_token" in url ->
                        """{"data":{"attributes":{"token":"anon-tok"}}}"""
                    "feature-flags/decisions" in url -> {
                        labsCalls++
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}}}"""
                    }
                    "/login" in url -> return FetchResult(
                        status = 400,
                        bytes = """{"errors":[{"status":"400","code":"arkoseRequired","detail":"challenge required"}]}""".toByteArray(),
                    )
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider(
                """{"username":"viewer@example.com","password":"secret","keyId":"key-1","hmacKey":"c2VjcmV0"}""",
                b,
            ).login()
        }
        assertTrue(
            failure.message!!.endsWith("Max needs a security check but the labs config did not include the Arkose site key — try again"),
            failure.message!!,
        )
        assertFalse(failure.message!!.contains("ARKOSE_CHALLENGE"), failure.message!!)
        // Parent behaviour: labs is refetched when its Arkose fields are
        // missing even with a cached HMAC key; the refetched reply here
        // still carries no site key, so the named error stands.
        assertEquals(1, labsCalls)
    }
    }

    @Test
    fun arkose_required_without_api_domain_is_named_error() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "v2_token" in url ->
                        """{"data":{"attributes":{"anonymous":true,"realm":"bolt","token":"anon-tok"}}}"""
                    "feature-flags/decisions" in url ->
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}},"arkose":{"config":{"disableArkose":false,"siteKeys":{"loginForm":"site-key-123"}}}}"""
                    "/login" in url -> return FetchResult(
                        status = 400,
                        bytes = """{"errors":[{"status":"400","code":"arkoseRequired","detail":"challenge required"}]}""".toByteArray(),
                    )
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"username":"viewer@example.com","password":"secret"}""", b).login()
        }
        assertTrue(
            failure.message!!.endsWith("Max needs a security check but the labs config did not include the Arkose site key — try again"),
            failure.message!!,
        )
        assertFalse(failure.message!!.contains("ARKOSE_CHALLENGE"), failure.message!!)
    }
    }

    @Test
    fun arkose_required_without_labs_site_key_is_named_error_not_blank_marker() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "v2_token" in url ->
                        """{"data":{"attributes":{"anonymous":true,"realm":"bolt","token":"anon-tok"}}}"""
                    "feature-flags/decisions" in url ->
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}}}"""
                    "/fred/dx" in url ->
                        """{"data":{"type":"arkoseDataExchange","attributes":{"blob":"fred-blob-xyz"}}}"""
                    "/login" in url -> return FetchResult(
                        status = 400,
                        bytes = """{"errors":[{"status":"400","code":"arkose.required","detail":"challenge required"}]}""".toByteArray(),
                    )
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"username":"viewer@example.com","password":"secret"}""", b).login()
        }
        // No labs Arkose flag and no config fallback: never emit a marker
        // with blank fields (the host rejects it and the raw marker would
        // leak into lastError); name the missing labs config instead.
        assertTrue(
            failure.message!!.endsWith("Max needs a security check but the labs config did not include the Arkose site key — try again"),
            failure.message!!,
        )
        assertFalse(failure.message!!.contains("ARKOSE_CHALLENGE"), failure.message!!)
        assertFalse(failure.message!!.contains("fred-blob-xyz"), failure.message!!)
    }
    }

    @Test
    fun fred_disable_flag_takes_disabled_branch_and_persists() { runBlocking {
        // The fred exchange itself can disable Arkose for this exchange
        // (data.da): no challenge is offered, the disabled-branch text
        // is shown, and the flag persists like a labs disable.
        val store = mutableMapOf("username" to "viewer@example.com", "password" to "secret")
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "v2_token" in url ->
                        """{"data":{"attributes":{"token":"anon-tok"}}}"""
                    "feature-flags/decisions" in url ->
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}},"arkose":{"config":{"apiDomain":"https://arkose.example/v2","disableArkose":false,"siteKeys":{"loginForm":"site-key-123"}}}}"""
                    "/fred/dx" in url ->
                        """{"data":{"da":true,"type":"arkoseDataExchange","attributes":{"blob":"fred-blob-xyz"}}}"""
                    "/login" in url -> return FetchResult(
                        status = 400,
                        bytes = """{"errors":[{"code":"arkoseRequired","detail":"challenge required"}]}""".toByteArray(),
                    )
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val p = JsStreamProvider(
            manifest = JsPluginManifest.parse(pluginSource()),
            displayName = "Max",
            configJson = storeJson(store),
            network = b,
            titleFor = { _, _ -> "Space Show" to 2024 },
            onSaveConfig = { updates -> store.putAll(updates) },
        )
        val failure = assertFailsWith<IllegalStateException> { p.login() }
        assertTrue(
            failure.message!!.endsWith("Max sign-in failed: arkoseRequired — Max asked for a security challenge this plugin cannot complete; sign in once in the official Max app, then try again"),
            failure.message!!,
        )
        assertFalse(failure.message!!.contains("ARKOSE_CHALLENGE"), failure.message!!)
        assertEquals("true", store["arkoseDisabled"])
    }
    }

    @Test
    fun login_returns_labs_arkose_site_key_with_session() { runBlocking {
        val b = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                val payload = when {
                    "v2_token" in url && headers["Authorization"] == "Bearer gi-tok" ->
                        """{"data":{"attributes":{"token":"access-tok"}},"included":[{"attributes":{"token":"refresh-tok"}}]}"""
                    "v2_token" in url ->
                        """{"data":{"attributes":{"token":"anon-tok"}}}"""
                    "feature-flags/decisions" in url ->
                        """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}},"arkose":{"config":{"apiDomain":"https://a4gds3vfh.hbomax.com/v2","disableArkose":false,"siteKeys":{"loginForm":"site-key-123"}}}}"""
                    "/login" in url -> """{"data":{"attributes":{"token":"gi-tok"}}}"""
                    "profiles/selected" in url -> """{"id":"prof-1","isDefault":true}"""
                    else -> return FetchResult(status = 404, bytes = ByteArray(0))
                }
                return FetchResult(status = 200, bytes = payload.toByteArray())
            }
        }
        val session = provider("""{"username":"viewer@example.com","password":"secret"}""", b).login()
        assertEquals("site-key-123", session["arkoseSiteKey"])
        assertEquals("https://a4gds3vfh.hbomax.com/v2", session["arkoseApiDomain"])
        assertEquals("false", session["arkoseDisabled"])
        assertFalse(session.containsKey("arkoseToken"), session.toString())
    }
    }
}
