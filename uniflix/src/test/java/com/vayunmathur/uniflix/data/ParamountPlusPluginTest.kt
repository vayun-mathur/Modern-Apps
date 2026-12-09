package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.MediaType
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** The shipped Paramount+ plugin file, driven through the real JS engine with a stubbed network. */
class ParamountPlusPluginTest {

    private fun pluginSource(): String {
        val candidates = listOf(
            File("plugins/paramountplus.js"),
            File("uniflix/plugins/paramountplus.js"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("paramountplus.js not found from ${File(".").absolutePath}")
        return file.readText()
    }

    private fun bridge() = object : NetworkBridge {
        override suspend fun fetch(
            url: String,
            method: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): FetchResult {
            if ("apps/user/ip.json" in url) {
                return FetchResult(
                    status = 200,
                    bytes = """{"success":true,"ip":"203.0.113.9","region":"US"}""".toByteArray(),
                )
            }
            if ("auth/login.json" in url) {
                return FetchResult(
                    status = 200,
                    bytes = """{"success":true}""".toByteArray(),
                    headers = mapOf(
                        "set-cookie" to listOf("sess=abc123; Path=/; HttpOnly", "uid=7; Path=/"),
                    ),
                )
            }
            if ("login/status.json" in url) {
                // Anonymous/dead shape probed live: success:false,
                // isLoggedIn:false; a live cookie confirms the user.
                val cookie = headers["Cookie"].orEmpty()
                val loggedIn = cookie.isNotBlank() && "dead" !in cookie && "stale" !in cookie
                return FetchResult(
                    status = 200,
                    bytes = if (loggedIn) {
                        """{"success":true,"isLoggedIn":true,"userId":7,"ppid":"pp-7"}""".toByteArray()
                    } else {
                        """{"success":false,"isLoggedIn":false,"errors":"User is not logged in please log in."}"""
                            .toByteArray()
                    },
                )
            }
            val payload = when {
                "contentsearch/search.json" in url -> """
                    {"terms":[
                      {"term_type":"show","show_id":42,"title":"Space Show"},
                      {"term_type":"movie","movie_content_id":"mv-space","title":"Space Show: The Movie"}
                    ]}
                """.trimIndent()
                "menu.json" in url -> """
                    {"showMenu":[{"links":[
                      {"title":"Episodes","videoConfigUniqueName":"SHOW_LANDING_EPISODES"}
                    ]}]}
                """.trimIndent()
                "videos/config/" in url -> """{"sectionIds":[7]}"""
                "videos/section/" in url -> if ("begin=100" in url) """
                    {"sectionItems":{"itemCount":101,"itemList":[
                      {"contentId":"ep-s2e3","seasonNum":"2","episodeNum":"3","title":"The Turn"}
                    ]}}
                """.trimIndent() else {
                    // A full rows=100 page (the plugin's request size):
                    // begin advances by the returned count, so the
                    // matching episode lands at begin=100.
                    val fillers = (1..100).joinToString(",") { n ->
                        """{"contentId":"ep-s1e$n","seasonNum":"1","episodeNum":"$n","title":"Episode $n"}"""
                    }
                    """{"sectionItems":{"itemCount":101,"itemList":[$fillers]}}"""
                }
                // Matches both Topaz POST endpoints (session-token and
                // anonymous-session-token share the suffix).
                "session-token.json" in url ->
                    """{"success":true,"streamingUrl":"https://cdn.example/space-show.mpd","url":"https://lic.example/wv","ls_session":"tok-123"}"""
                else -> return FetchResult(status = 404, bytes = ByteArray(0))
            }
            return FetchResult(status = 200, bytes = payload.toByteArray())
        }
    }

    private fun provider(config: String) = JsStreamProvider(
        manifest = JsPluginManifest.parse(pluginSource()),
        displayName = "Paramount+",
        configJson = config,
        network = bridge(),
        // The app supplies the catalog title via its keyless TMDB proxy;
        // the plugin never sees a TMDB key.
        titleFor = { _, _ -> "Space Show" to 2024 },
    )

    @Test
    fun resolves_episode_by_tmdb_season_episode_to_stream_and_drm() { runBlocking {
        val source = provider(
            """{"cookie":"sess=1","licenseUrl":"https://lic.example/wv"}""",
        ).resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("https://cdn.example/space-show.mpd", source.streamUrl)
        assertEquals("The Turn", source.title)
        assertEquals("https://lic.example/wv", source.drm?.licenseUrl)
        assertEquals("Bearer tok-123", source.drm?.headers?.get("Authorization"))
        assertEquals("widevine", source.drm?.scheme)
        assertEquals("sess=1", source.headers["Cookie"])
    }
    }

    @Test
    fun late_season_episode_resolves_with_the_season_filter() { runBlocking {
        var sectionUrl = ""
        val base = bridge()
        val net = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                if ("videos/section/" in url) {
                    sectionUrl = url
                    return FetchResult(
                        status = 200,
                        bytes = """{"sectionItems":{"itemCount":2,"itemList":[
                          {"contentId":"ep-s12e4","seasonNum":12,"episodeNum":4,"title":"Before"},
                          {"contentId":"ep-s12e5","seasonNum":12,"episodeNum":5,"title":"Late Turn"}
                        ]}}""".toByteArray(),
                    )
                }
                return base.fetch(url, method, headers, body)
            }
        }
        val source = providerOn(net, """{"cookie":"sess=1"}""")
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 12, episode = 5)
        assertEquals("Late Turn", source.title)
        assertTrue(sectionUrl.contains("seasonNum=12"), sectionUrl)
    }
    }

    @Test
    fun login_exchanges_credentials_for_a_session_cookie() { runBlocking {
        val session = provider("""{"username":"viewer@example.com","password":"secret"}""").login()
        assertEquals("sess=abc123; uid=7", session["cookie"])
    }
    }

    @Test
    fun lazy_sign_in_persists_cookie_and_device_at_mint_despite_later_failure() { runBlocking {
        // Credentials-only resolve lazily logs in, then search fails:
        // the minted cookie/deviceId must already be saved, not lost
        // with the throw (the next resolve would mint another device).
        val net = replacing(
            "contentsearch/search.json",
            FetchResult(status = 500, bytes = "<html>Gateway ErrorMarker</html>".toByteArray()),
        )
        val saved = mutableListOf<Map<String, String>>()
        val failure = assertFailsWith<IllegalStateException> {
            providerWith(net, """{"username":"viewer@example.com","password":"secret"}""") { saved += it }
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("Gateway ErrorMarker"), failure.message)
        assertTrue(
            saved.any { it["cookie"] == "sess=abc123; uid=7" && !it["deviceId"].isNullOrBlank() },
            saved.toString(),
        )
    }
    }

    @Test
    fun resolve_signs_in_automatically_when_only_credentials_are_stored() { runBlocking {
        val source = provider("""{"username":"viewer@example.com","password":"secret"}""")
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("https://cdn.example/space-show.mpd", source.streamUrl)
        assertEquals("sess=abc123; uid=7", source.headers["Cookie"])
    }
    }

    @Test
    fun resolve_needs_no_tmdb_key_only_credentials() { runBlocking {
        // No tmdbApiKey anywhere: the host-passed title is enough, and the
        // stored session cookie is used for the stream request.
        val source = provider("""{"cookie":"sess=1"}""")
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("https://cdn.example/space-show.mpd", source.streamUrl)
    }
    }

    @Test
    fun non_string_config_values_are_treated_as_absent() { runBlocking {
        // A numeric cookie / object deviceType must not be coerced into
        // a Cookie header or a URL path segment; both read as absent.
        val source = provider("""{"cookie":123,"deviceType":{"x":1}}""")
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("https://cdn.example/space-show.mpd", source.streamUrl)
        assertEquals(null, source.headers["Cookie"])
    }
    }

    @Test
    fun login_failure_surfaces_the_server_error_code() { runBlocking {
        val failing = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult = FetchResult(
                status = 200,
                bytes = """{"success":false,"maxLoginAttempts":false,"errorCode":"INVALID_CREDENTIALS"}"""
                    .toByteArray(),
            )
        }
        val p = JsStreamProvider(
            manifest = JsPluginManifest.parse(pluginSource()),
            displayName = "Paramount+",
            configJson = """{"username":"viewer@example.com","password":"wrong"}""",
            network = failing,
            titleFor = { _, _ -> "Space Show" to 2024 },
        )
        val failure = assertFailsWith<IllegalStateException> { p.login() }
        assertTrue(failure.message!!.contains("INVALID_CREDENTIALS"), failure.message)
    }
    }

    @Test
    fun lazy_signin_failure_surfaces_the_login_error_not_a_topaz_error() { runBlocking {
        val net = replacing(
            "auth/login.json",
            FetchResult(
                status = 200,
                bytes = """{"success":false,"maxLoginAttempts":false,"errorCode":"INVALID_CREDENTIALS"}"""
                    .toByteArray(),
            ),
        )
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"username":"viewer@example.com","password":"wrong"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("INVALID_CREDENTIALS"), failure.message)
    }
    }

    @Test
    fun expired_cookie_relogs_in_once_and_retries_topaz() { runBlocking {
        var topazCalls = 0
        val base = bridge()
        val expiring = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                if ("irdeto-control/session-token.json" in url) {
                    topazCalls++
                    if (topazCalls == 1) {
                        return FetchResult(
                            status = 200,
                            bytes = """{"success":false,"message":"session expired"}""".toByteArray(),
                        )
                    }
                }
                return base.fetch(url, method, headers, body)
            }
        }
        val p = JsStreamProvider(
            manifest = JsPluginManifest.parse(pluginSource()),
            displayName = "Paramount+",
            configJson = """{"cookie":"sess=stale","username":"viewer@example.com","password":"secret"}""",
            network = expiring,
            titleFor = { _, _ -> "Space Show" to 2024 },
        )
        val source = p.resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("https://cdn.example/space-show.mpd", source.streamUrl)
        assertEquals(2, topazCalls)
    }
    }

    @Test
    fun re_login_cookie_is_saved_even_when_retried_playback_fails() { runBlocking {
        val (net, cap) = capturing { call ->
            if (call in 1..2) FetchResult(
                status = 200,
                bytes = """{"success":false,"isLoggedIn":false,"message":"session expired"}""".toByteArray(),
            ) else null
        }
        val saved = mutableListOf<Map<String, String>>()
        val failure = assertFailsWith<IllegalStateException> {
            providerWith(
                net,
                """{"cookie":"sess=stale","username":"viewer@example.com","password":"secret"}""",
            ) { saved += it }.resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("session expired"), failure.message)
        assertEquals(1, cap.logins)
        assertEquals(2, cap.topazBodies.size)
        // The fresh cookie was persisted before the retry, so the
        // retry's failure cannot discard the successful re-login.
        assertTrue(saved.any { it["cookie"] == "sess=abc123; uid=7" }, saved.toString())
    }
    }

    /** Wraps the base bridge, counting logins and capturing Topaz calls. */
    private fun capturing(
        topaz: (call: Int) -> FetchResult?,
    ): Pair<NetworkBridge, Captures> {
        val captures = Captures()
        val base = bridge()
        val bridge = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                if ("auth/login.json" in url) {
                    captures.logins++
                    captures.loginBodies += body?.toString(Charsets.UTF_8).orEmpty()
                }
                if ("irdeto-control/session-token.json" in url) {
                    captures.topazBodies += body?.toString(Charsets.UTF_8).orEmpty()
                    captures.topazCookies += headers["Cookie"].orEmpty()
                    captures.topazUrls += url
                    topaz(captures.topazBodies.size)?.let { return it }
                }
                return base.fetch(url, method, headers, body)
            }
        }
        return bridge to captures
    }

    private class Captures {
        var logins = 0
        val loginBodies = mutableListOf<String>()
        val topazBodies = mutableListOf<String>()
        val topazCookies = mutableListOf<String>()
        val topazUrls = mutableListOf<String>()
    }

    private fun providerWith(network: NetworkBridge, config: String) = JsStreamProvider(
        manifest = JsPluginManifest.parse(pluginSource()),
        displayName = "Paramount+",
        configJson = config,
        network = network,
        titleFor = { _, _ -> "Space Show" to 2024 },
    )

    private fun fakeCrypto(onClose: (ByteArray) -> Unit = {}) = object : WidevineCrypto {
        override fun provideKeyResponse(sessionId: ByteArray, keyResponse: ByteArray) = Unit
        override fun encrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, plain: ByteArray) = plain
        override fun decrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, cipher: ByteArray) = cipher
        override fun sign(sessionId: ByteArray, keyId: ByteArray, data: ByteArray) = data
        override fun verify(sessionId: ByteArray, keyId: ByteArray, data: ByteArray, signature: ByteArray) = true
        override fun closeSession(sessionId: ByteArray) = onClose(sessionId)
    }

    private fun providerWith(
        network: NetworkBridge,
        config: String,
        widevineKeyRequest: (() -> String)?,
        widevineCrypto: WidevineCrypto? = null,
    ) = JsStreamProvider(
        manifest = JsPluginManifest.parse(pluginSource()),
        displayName = "Paramount+",
        configJson = config,
        network = network,
        titleFor = { _, _ -> "Space Show" to 2024 },
        widevineKeyRequest = widevineKeyRequest,
        widevineCrypto = widevineCrypto,
    )

    private fun providerWith(
        network: NetworkBridge,
        config: String,
        onSaveConfig: (Map<String, String>) -> Unit,
    ) = JsStreamProvider(
        manifest = JsPluginManifest.parse(pluginSource()),
        displayName = "Paramount+",
        configJson = config,
        network = network,
        titleFor = { _, _ -> "Space Show" to 2024 },
        onSaveConfig = onSaveConfig,
    )

    @Test
    fun geo_failure_surfaces_message_verbatim_without_relogin() { runBlocking {
        val (net, cap) = capturing { call ->
            if (call == 1) FetchResult(
                status = 200,
                bytes = """{"success":false,"invalidIp":true,"isInVPN":false,"rulesMatched":true,"message":"Not available in your region"}"""
                    .toByteArray(),
            ) else null
        }
        val failure = assertFailsWith<IllegalStateException> {
            providerWith(net, """{"cookie":"sess=1","username":"viewer@example.com","password":"secret"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("Not available in your region"), failure.message)
        assertEquals(0, cap.logins)
        assertEquals(1, cap.topazBodies.size)
    }
    }

    @Test
    fun fresh_signin_failure_does_not_sign_in_a_second_time() { runBlocking {
        val (net, cap) = capturing { call ->
            if (call == 1) FetchResult(
                status = 200,
                bytes = """{"success":false,"message":"session rejected"}""".toByteArray(),
            ) else null
        }
        val failure = assertFailsWith<IllegalStateException> {
            providerWith(net, """{"username":"viewer@example.com","password":"secret"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("session rejected"), failure.message)
        // One lazy sign-in for the resolve; a just-minted cookie cannot be
        // expired, so Topaz must not trigger a second one.
        assertEquals(1, cap.logins)
        assertEquals(1, cap.topazBodies.size)
    }
    }

    @Test
    fun signin_and_playback_present_the_same_device_id() { runBlocking {
        val (net, cap) = capturing { null }
        providerWith(net, """{"username":"viewer@example.com","password":"secret"}""")
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        val loginDevice = Regex("deviceId=([^&]+)").find(cap.loginBodies.single())!!.groupValues[1]
        assertTrue(loginDevice.isNotEmpty())
        assertTrue(
            cap.topazBodies.single().contains(""""deviceId":"$loginDevice""""),
            cap.topazBodies.single(),
        )
    }
    }

    @Test
    fun expired_cookie_retry_reuses_the_same_device_and_fresh_cookie() { runBlocking {
        val (net, cap) = capturing { call ->
            if (call == 1) FetchResult(
                status = 200,
                bytes = """{"success":false,"message":"session expired"}""".toByteArray(),
            ) else null
        }
        val source = providerWith(
            net,
            """{"cookie":"sess=stale","deviceId":"dev-fixed","username":"viewer@example.com","password":"secret"}""",
        ).resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("https://cdn.example/space-show.mpd", source.streamUrl)
        assertEquals(1, cap.logins)
        assertEquals(2, cap.topazBodies.size)
        assertTrue(cap.topazBodies.all { """"deviceId":"dev-fixed"""" in it }, cap.topazBodies.toString())
        assertEquals("sess=stale", cap.topazCookies[0])
        assertEquals("sess=abc123; uid=7", cap.topazCookies[1])
    }
    }

    @Test
    fun minted_device_id_is_persisted_at_mint_time_despite_playback_failure() { runBlocking {
        // Stored cookie, no stored deviceId: resolve mints one for
        // Topaz. Even when playback then throws, the minted id must
        // already be saved, so the next resolve presents the same device.
        val (net, cap) = capturing { call ->
            if (call == 1) FetchResult(
                status = 200,
                bytes = """{"success":false,"invalidIp":true,"isInVPN":false,"rulesMatched":true,"message":"Not available in your region"}"""
                    .toByteArray(),
            ) else null
        }
        val saved = mutableListOf<Map<String, String>>()
        val failure = assertFailsWith<IllegalStateException> {
            providerWith(net, """{"cookie":"sess=1"}""") { saved += it }
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("Not available in your region"), failure.message)
        val bodyDevice = Regex(""""deviceId":"([^"]+)"""").find(cap.topazBodies.single())!!.groupValues[1]
        assertTrue(bodyDevice.isNotBlank())
        assertTrue(saved.any { it["deviceId"] == bodyDevice }, saved.toString())
    }
    }

    @Test
    fun minted_device_id_is_in_resolve_session_field_without_usaveconfig_host() { runBlocking {
        // Direct engine call with no saveConfig host: __usaveconfig
        // has nowhere to go, so persistence depends on the resolve
        // result's session field carrying the minted deviceId.
        val (net, cap) = capturing { null }
        val engine = JsPluginEngine(
            manifest = JsPluginManifest.parse(pluginSource()),
            network = net,
        )
        val raw = engine.resolve(
            """{"tmdb":42,"type":"series","season":2,"episode":3,"config":"{\"cookie\":\"sess=1\"}","title":"Space Show","year":2024}""",
        )
        val bodyDevice = Regex(""""deviceId":"([^"]+)"""").find(cap.topazBodies.single())!!.groupValues[1]
        val sessionDevice = Regex(""""session":\{"deviceId":"([^"]+)"""").find(raw)?.groupValues?.get(1)
        assertEquals(bodyDevice, sessionDevice, raw)
    }
    }

    @Test
    fun failed_ip_lookup_omits_ip_address_instead_of_sending_empty() { runBlocking {
        val base = bridge()
        val noIp = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                if ("apps/user/ip.json" in url) return FetchResult(status = 503, bytes = ByteArray(0))
                return base.fetch(url, method, headers, body)
            }
        }
        val (net, cap) = capturing { null }
        val merged = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                if ("apps/user/ip.json" in url) return noIp.fetch(url, method, headers, body)
                return net.fetch(url, method, headers, body)
            }
        }
        providerWith(merged, """{"cookie":"sess=1"}""")
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertTrue("ipAddress" !in cap.topazBodies.single(), cap.topazBodies.single())
    }
    }

    @Test
    fun topaz_post_uses_v34_and_sends_live_ip_region() { runBlocking {
        val (net, cap) = capturing { null }
        providerWith(net, """{"cookie":"sess=1"}""")
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertTrue(cap.topazUrls.single().contains("/apps-api/v3.4/"), cap.topazUrls.toString())
        assertTrue(cap.topazBodies.single().contains(""""clientRegion":"US""""), cap.topazBodies.single())
        assertTrue(cap.topazBodies.single().contains(""""ipAddress":"203.0.113.9""""), cap.topazBodies.single())
    }
    }

    @Test
    fun topaz_body_matches_official_serializer_shape() { runBlocking {
        // Dexdump of c9l.f (classes3.dex): platform is the Conviva app
        // name, version is "<platform> <appVersion>", drm/drmLevel split
        // "widevine:L1", video/audio support are omitted, and the
        // supplemental platform type is "mobile" with bundle com.cbs.ott.
        val (net, cap) = capturing { null }
        providerWith(
            net, """{"cookie":"sess=1"}""",
            widevineKeyRequest = { """{"keyRequest":"AA==","provisionRequest":"AA==","duid":"AA==","sessionId":"AQID","securityLevel":"L1"}""" },
            widevineCrypto = fakeCrypto(),
        ).resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        val body = cap.topazBodies.single()
        assertTrue(body.contains(""""platform":"PP_AndroidApp""""), body)
        assertTrue(body.contains(""""version":"PP_AndroidApp 17.5.0""""), body)
        assertTrue(body.contains(""""drm":"widevine""""), body)
        assertTrue(body.contains(""""drmLevel":["L1"]"""), body)
        assertTrue(body.contains(""""download":false"""), body)
        assertTrue("videoSupport" !in body, body)
        assertTrue("audioSupport" !in body, body)
        assertTrue(body.contains(""""platformType":"mobile""""), body)
        assertTrue(body.contains(""""bundle":"com.cbs.ott""""), body)
        assertTrue("streamType" !in body, body)
        assertTrue(body.contains(""""userAgent":"Paramount+/17.5.0 (com.cbs.app; build:420001043; Android SDK 37; mobile; Pixel 9 Pro XL)""""), body)
        assertTrue(""""domain":""" !in body, body)
    }
    }

    @Test
    fun drm_level_comes_from_the_host_widevine_security_level() { runBlocking {
        val (net, cap) = capturing { null }
        var closed: ByteArray? = null
        providerWith(
            net, """{"cookie":"sess=1"}""",
            widevineKeyRequest = { """{"keyRequest":"AA==","provisionRequest":"AA==","duid":"AA==","sessionId":"AQID","securityLevel":"L3"}""" },
            widevineCrypto = fakeCrypto { closed = it },
        ).resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertTrue(cap.topazBodies.single().contains(""""drmLevel":["L3"]"""), cap.topazBodies.single())
        assertEquals(listOf<Byte>(1, 2, 3), closed?.toList())
    }
    }

    @Test
    fun drm_level_is_the_host_reported_level_verbatim_not_coerced() { runBlocking {
        val (net, cap) = capturing { null }
        providerWith(
            net, """{"cookie":"sess=1"}""",
            widevineKeyRequest = { """{"keyRequest":"AA==","provisionRequest":"AA==","duid":"AA==","sessionId":"AQID","securityLevel":"L2"}""" },
            widevineCrypto = fakeCrypto(),
        ).resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertTrue(cap.topazBodies.single().contains(""""drmLevel":["L2"]"""), cap.topazBodies.single())
    }
    }

    @Test
    fun drm_level_is_refetched_for_the_relogin_retry_attempt() { runBlocking {
        val (net, cap) = capturing { call ->
            if (call == 1) FetchResult(
                status = 200,
                bytes = """{"success":false,"isLoggedIn":false,"message":"session expired"}""".toByteArray(),
            ) else null
        }
        var levelCalls = 0
        val source = providerWith(
            net, """{"cookie":"sess=stale","username":"viewer@example.com","password":"secret"}""",
            widevineKeyRequest = {
                levelCalls++
                """{"keyRequest":"AA==","provisionRequest":"AA==","duid":"AA==","sessionId":"AQID","securityLevel":"L${if (levelCalls == 1) 3 else 1}"}"""
            },
            widevineCrypto = fakeCrypto(),
        ).resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("https://cdn.example/space-show.mpd", source.streamUrl)
        assertEquals(2, cap.topazBodies.size)
        assertTrue(cap.topazBodies[0].contains(""""drmLevel":["L3"]"""), cap.topazBodies[0])
        assertTrue(cap.topazBodies[1].contains(""""drmLevel":["L1"]"""), cap.topazBodies[1])
        assertEquals(2, levelCalls)
    }
    }

    @Test
    fun drm_level_is_omitted_when_the_widevine_bridge_fails() { runBlocking {
        val (net, cap) = capturing { null }
        val source = providerWith(
            net, """{"cookie":"sess=1"}""",
            widevineKeyRequest = { throw IllegalStateException("Widevine CDM unavailable") },
            widevineCrypto = fakeCrypto(),
        ).resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("https://cdn.example/space-show.mpd", source.streamUrl)
        assertTrue("drmLevel" !in cap.topazBodies.single(), cap.topazBodies.single())
    }
    }

    @Test
    fun preroll_only_post_reply_is_not_returned_as_the_stream() { runBlocking {
        // The POST serializer (sam) has no preroll/postroll fields; those
        // lists belong to the GET flow, and a preroll is an ad, not the
        // content — it must never stand in for streamingUrl.
        val (net, _) = capturing { call ->
            if (call == 1) FetchResult(
                status = 200,
                bytes = """{"success":true,"url":"https://lic.example/wv","prerollStreamingUrls":["https://cdn.example/pre.mpd"]}"""
                    .toByteArray(),
            ) else null
        }
        val failure = assertFailsWith<IllegalStateException> {
            providerWith(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("hasStreamingUrl=false"), failure.message)
    }
    }

    @Test
    fun supplemental_sends_standalone_values_and_omits_session_state() { runBlocking {
        val (net, cap) = capturing { null }
        providerWith(net, """{"cookie":"sess=1"}""")
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        val body = cap.topazBodies.single()
        assertTrue(body.contains(""""coppa":"0""""), body)
        assertTrue(body.contains(""""continuousPlay":"0""""), body)
        assertTrue(body.contains(""""continuousPlaySession":"0""""), body)
        assertTrue(body.contains(""""continuousPlayPreroll":"0""""), body)
        assertTrue(body.contains(""""endCard":"false""""), body)
        assertTrue("vguid" !in body, body)
        assertTrue("subsession" !in body, body)
        assertTrue("mopsData" !in body, body)
        assertTrue("callSignId" !in body, body)
        assertTrue("recommended" !in body, body)
    }
    }

    @Test
    fun refreshed_cookie_is_reported_for_config_persistence() { runBlocking {
        val (net, cap) = capturing { call ->
            if (call == 1) FetchResult(
                status = 200,
                bytes = """{"success":false,"isLoggedIn":false,"errors":"User is not logged in please log in."}"""
                    .toByteArray(),
            ) else null
        }
        val saved = mutableListOf<Map<String, String>>()
        val source = providerWith(
            net,
            """{"cookie":"sess=stale","deviceId":"dev-fixed","username":"viewer@example.com","password":"secret"}""",
        ) { saved += it }.resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("https://cdn.example/space-show.mpd", source.streamUrl)
        assertTrue(saved.any { it["cookie"] == "sess=abc123; uid=7" }, saved.toString())
    }
    }


    /** Base bridge with one URL family replaced by [replacement]. */
    private fun replacing(match: String, replacement: FetchResult): NetworkBridge {
        val base = bridge()
        return object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult = if (match in url) replacement else base.fetch(url, method, headers, body)
        }
    }

    private fun providerOn(network: NetworkBridge, config: String) = JsStreamProvider(
        manifest = JsPluginManifest.parse(pluginSource()),
        displayName = "Paramount+",
        configJson = config,
        network = network,
        titleFor = { _, _ -> "Space Show" to 2024 },
    )


    @Test
    fun search_http_500_html_body_surfaces_verbatim() { runBlocking {
        val net = replacing(
            "contentsearch/search.json",
            FetchResult(status = 500, bytes = "<html>Gateway ErrorMarker</html>".toByteArray()),
        )
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("500"), failure.message)
        assertTrue(failure.message!!.contains("Gateway ErrorMarker"), failure.message)
    }
    }

    @Test
    fun search_null_json_body_is_a_malformed_diagnostic() { runBlocking {
        val net = replacing(
            "contentsearch/search.json",
            FetchResult(status = 200, bytes = "null".toByteArray()),
        )
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("malformed JSON"), failure.message)
    }
    }

    @Test
    fun search_without_terms_list_is_a_diagnostic_not_a_type_error() { runBlocking {
        val net = replacing(
            "contentsearch/search.json",
            FetchResult(status = 200, bytes = """{"success":true}""".toByteArray()),
        )
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("no terms list"), failure.message)
    }
    }

    @Test
    fun menu_without_show_menu_is_a_diagnostic() { runBlocking {
        val net = replacing("menu.json", FetchResult(status = 200, bytes = "{}".toByteArray()))
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("no showMenu"), failure.message)
    }
    }

    @Test
    fun config_without_section_ids_is_a_diagnostic() { runBlocking {
        val net = replacing(
            "videos/config/",
            FetchResult(status = 200, bytes = """{"results":[]}""".toByteArray()),
        )
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("has no sectionIds"), failure.message)
    }
    }

    @Test
    fun section_without_item_list_is_a_diagnostic() { runBlocking {
        val net = replacing(
            "videos/section/",
            FetchResult(status = 200, bytes = """{"sectionItems":{}}""".toByteArray()),
        )
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("has no itemList"), failure.message)
    }
    }

    @Test
    fun login_http_500_html_body_surfaces_verbatim() { runBlocking {
        val net = replacing(
            "auth/login.json",
            FetchResult(status = 500, bytes = "<html>Login GatewayMarker</html>".toByteArray()),
        )
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"username":"viewer@example.com","password":"secret"}""").login()
        }
        assertTrue(failure.message!!.contains("500"), failure.message)
        assertTrue(failure.message!!.contains("Login GatewayMarker"), failure.message)
    }
    }

    @Test
    fun topaz_null_stream_fields_surface_diagnostic_flags() { runBlocking {
        val (net, _) = capturing { call ->
            if (call == 1) FetchResult(
                status = 200,
                bytes = """{"success":true,"streamingUrl":null,"ls_session":null,"url":null}""".toByteArray(),
            ) else null
        }
        val failure = assertFailsWith<IllegalStateException> {
            providerWith(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("hasStreamingUrl=false"), failure.message)
    }
    }

    @Test
    fun numeric_and_string_ids_resolve_and_content_id_is_sent_as_string() { runBlocking {
        val base = bridge()
        val net = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult = when {
                "contentsearch/search.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"terms":[{"term_type":"show","show_id":"42","title":"Space Show"}]}""".toByteArray(),
                )
                "videos/config/" in url -> FetchResult(
                    status = 200,
                    bytes = """{"sectionIds":["7"]}""".toByteArray(),
                )
                "videos/section/" in url -> FetchResult(
                    status = 200,
                    bytes = """{"sectionItems":{"itemCount":"1","itemList":[{"contentId":9001,"seasonNum":2,"episodeNum":3,"title":"The Turn"}]}}""".toByteArray(),
                )
                else -> base.fetch(url, method, headers, body)
            }
        }
        val (counting, cap) = capturing { null }
        val merged = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                if ("irdeto-control/session-token.json" in url) return counting.fetch(url, method, headers, body)
                return net.fetch(url, method, headers, body)
            }
        }
        // capturing() wraps the standard bridge for Topaz; route the custom
        // catalogue through net and let capturing record the Topaz body.
        val source = providerOn(merged, """{"cookie":"sess=1"}""")
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("https://cdn.example/space-show.mpd", source.streamUrl)
        assertTrue(cap.topazBodies.single().contains(""""contentId":"9001""""), cap.topazBodies.single())
    }
    }


    @Test
    fun huge_item_count_lie_stops_at_the_paging_budget() { runBlocking {
        var sectionCalls = 0
        val base = bridge()
        val net = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                if ("videos/section/" in url) {
                    sectionCalls++
                    val items = (1..50).joinToString(",") {
                        """{"contentId":"ep-x$it","seasonNum":"1","episodeNum":"$it","title":"Other $it"}"""
                    }
                    return FetchResult(
                        status = 200,
                        bytes = """{"sectionItems":{"itemCount":100000,"itemList":[$items]}}""".toByteArray(),
                    )
                }
                return base.fetch(url, method, headers, body)
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("paging budget"), failure.message)
        assertTrue(failure.message!!.contains("itemCount: 100000"), failure.message)
        // 15 pages in the single section, never an unbounded loop.
        assertEquals(15, sectionCalls)
    }
    }

    @Test
    fun many_sections_stop_at_the_total_page_budget() { runBlocking {
        var sectionCalls = 0
        val base = bridge()
        val net = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult = when {
                "videos/config/" in url -> FetchResult(
                    status = 200,
                    bytes = """{"sectionIds":[1,2,3,4,5,6,7,8,9,10]}""".toByteArray(),
                )
                "videos/section/" in url -> {
                    sectionCalls++
                    FetchResult(
                        status = 200,
                        bytes = """{"sectionItems":{"itemCount":100000,"itemList":[{"contentId":"ep-x","seasonNum":"1","episodeNum":"1","title":"Other"}]}}""".toByteArray(),
                    )
                }
                else -> base.fetch(url, method, headers, body)
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("paging budget"), failure.message)
        assertTrue(sectionCalls <= 30, "sectionCalls=$sectionCalls")
    }
    }


    @Test
    fun exact_title_beats_an_earlier_substring_term() { runBlocking {
        val base = bridge()
        val net = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult = when {
                "contentsearch/search.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"terms":[
                      {"term_type":"movie","movie_content_id":"mv-extra","title":"Space Show Extra"},
                      {"term_type":"movie","movie_content_id":"mv-exact","title":"Space Show"}
                    ]}""".toByteArray(),
                )
                "irdeto-control/session-token.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"success":true,"streamingUrl":"https://cdn.example/exact.mpd","url":"https://lic.example/wv","ls_session":"tok"}""".toByteArray(),
                )
                else -> base.fetch(url, method, headers, body)
            }
        }
        val source = providerOn(net, """{"cookie":"sess=1"}""")
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE, season = 0, episode = 0)
        assertEquals("https://cdn.example/exact.mpd", source.streamUrl)
    }
    }

    @Test
    fun subtitle_variant_matches_its_base_title_for_movies() { runBlocking {
        // Only the ": The Movie" variant exists; the catalog title is the base.
        val source = provider("""{"cookie":"sess=1"}""")
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE, season = 0, episode = 0)
        assertEquals("https://cdn.example/space-show.mpd", source.streamUrl)
        assertEquals("Space Show: The Movie", source.title)
    }
    }

    @Test
    fun year_disambiguates_same_title_terms() { runBlocking {
        val base = bridge()
        val net = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult = when {
                "contentsearch/search.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"terms":[
                      {"term_type":"show","show_id":41,"title":"Space Show"},
                      {"term_type":"show","show_id":42,"title":"Space Show"}
                    ]}""".toByteArray(),
                )
                // Search terms carry no year (f74 DTO); the year comes
                // from each candidate's show detail premiere date.
                "shows/41.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"show":{"results":[{"title":"Space Show","showPremiereDateStr":"1999-01-01 00:00:00"}]}}"""
                        .toByteArray(),
                )
                "shows/42.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"show":{"results":[{"title":"Space Show","showPremiereDateStr":"2024-01-01 00:00:00"}]}}"""
                        .toByteArray(),
                )
                // The 1999 show has no matching episode; picking it fails.
                "shows/41/menu.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"showMenu":[]}""".toByteArray(),
                )
                else -> base.fetch(url, method, headers, body)
            }
        }
        // Host catalog year is 2024, so show 42 must win despite coming second.
        val source = providerOn(net, """{"cookie":"sess=1"}""")
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("The Turn", source.title)
    }
    }

    @Test
    fun same_year_remake_candidates_are_ambiguous_not_played_at_random() { runBlocking {
        val base = bridge()
        val net = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult = when {
                "contentsearch/search.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"terms":[
                      {"term_type":"show","show_id":41,"title":"Space Show"},
                      {"term_type":"show","show_id":42,"title":"Space Show"}
                    ]}""".toByteArray(),
                )
                "shows/41.json" in url || "shows/42.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"show":{"results":[{"title":"Space Show","showPremiereDateStr":"2024-01-01 00:00:00"}]}}"""
                        .toByteArray(),
                )
                else -> base.fetch(url, method, headers, body)
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("ambiguous"), failure.message)
        assertTrue(failure.message!!.contains("41"), failure.message)
        assertTrue(failure.message!!.contains("42"), failure.message)
    }
    }

    @Test
    fun candidate_year_is_never_invented_from_title_text_or_non_dto_keys() { runBlocking {
        // Show 41's detail carries a "(2024)" title and non-DTO date
        // keys only; show 42's carries the DTO showPremiereDateStr
        // for 1999. With a 2024 catalog year there is no strict
        // exact-year candidate, so the match is ambiguous - the
        // title-text year must not make 41 play.
        val base = bridge()
        val net = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult = when {
                "contentsearch/search.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"terms":[
                      {"term_type":"show","show_id":41,"title":"Space Show"},
                      {"term_type":"show","show_id":42,"title":"Space Show"}
                    ]}""".toByteArray(),
                )
                "shows/41.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"show":{"results":[{"title":"Space Show (2024)","showPremiereDateMs":1704067200000,"premiereDate":"2024-01-01"}]}}"""
                        .toByteArray(),
                )
                "shows/42.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"show":{"results":[{"title":"Space Show","showPremiereDateStr":"1999-01-01 00:00:00"}]}}"""
                        .toByteArray(),
                )
                else -> base.fetch(url, method, headers, body)
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("ambiguous"), failure.message)
        assertTrue(failure.message!!.contains("year unknown"), failure.message)
    }
    }

    @Test
    fun movie_year_ignores_non_dto_date_keys_and_title_text() { runBlocking {
        val base = bridge()
        val net = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult = when {
                "contentsearch/search.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"terms":[
                      {"term_type":"movie","movie_content_id":"mv-a","title":"Space Show"},
                      {"term_type":"movie","movie_content_id":"mv-b","title":"Space Show"}
                    ]}""".toByteArray(),
                )
                "video/cid/" in url -> FetchResult(
                    status = 200,
                    bytes = """{"itemList":[{"title":"Space Show (2024)","_airDateISO":"2024-05-01T00:00:00-07:00","releaseDate":"2024-05-01"}]}"""
                        .toByteArray(),
                )
                else -> base.fetch(url, method, headers, body)
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.MOVIE, season = 0, episode = 0)
        }
        assertTrue(failure.message!!.contains("ambiguous"), failure.message)
    }
    }

    @Test
    fun movie_year_from_video_detail_picks_the_exact_year_remake() { runBlocking {
        val base = bridge()
        val net = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult = when {
                "contentsearch/search.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"terms":[
                      {"term_type":"movie","movie_content_id":"mv-old","title":"Space Show"},
                      {"term_type":"movie","movie_content_id":"mv-new","title":"Space Show"}
                    ]}""".toByteArray(),
                )
                "video/cid/mv-old" in url -> FetchResult(
                    status = 200,
                    bytes = """{"itemList":[{"title":"Space Show (1999)","originalReleaseYear":1999}]}""".toByteArray(),
                )
                "video/cid/mv-new" in url -> FetchResult(
                    status = 200,
                    bytes = """{"itemList":[{"title":"Space Show (2024)","airDate":"2024-05-01T00:00:00-07:00"}]}"""
                        .toByteArray(),
                )
                "irdeto-control/session-token.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"success":true,"streamingUrl":"https://cdn.example/new.mpd","url":"https://lic.example/wv","ls_session":"tok"}""".toByteArray(),
                )
                else -> base.fetch(url, method, headers, body)
            }
        }
        val (counting, cap) = capturing { null }
        val merged = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                if ("irdeto-control/session-token.json" in url) return counting.fetch(url, method, headers, body)
                return net.fetch(url, method, headers, body)
            }
        }
        val source = providerOn(merged, """{"cookie":"sess=1"}""")
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE, season = 0, episode = 0)
        assertEquals("https://cdn.example/space-show.mpd", source.streamUrl)
        assertTrue(cap.topazBodies.single().contains(""""contentId":"mv-new""""), cap.topazBodies.single())
    }
    }

    @Test
    fun movie_year_fallback_runs_when_video_cid_fetch_fails() { runBlocking {
        val base = bridge()
        val net = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult = when {
                "contentsearch/search.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"terms":[
                      {"term_type":"movie","movie_content_id":"mv-old","title":"Space Show"},
                      {"term_type":"movie","movie_content_id":"mv-new","title":"Space Show"}
                    ]}""".toByteArray(),
                )
                "video/cid/mv-old" in url -> FetchResult(
                    status = 200,
                    bytes = """{"itemList":[{"originalReleaseYear":1999}]}""".toByteArray(),
                )
                "video/cid/mv-new" in url -> FetchResult(status = 500, bytes = "down".toByteArray())
                "movies/mv-new" in url -> FetchResult(
                    status = 200,
                    bytes = """{"movie":{"title":"Space Show","movieContent":{"originalReleaseYear":2024,"airDate":1714521600000}}}"""
                        .toByteArray(),
                )
                else -> base.fetch(url, method, headers, body)
            }
        }
        val (counting, cap) = capturing { null }
        val merged = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                if ("irdeto-control/session-token.json" in url) return counting.fetch(url, method, headers, body)
                return net.fetch(url, method, headers, body)
            }
        }
        val source = providerOn(merged, """{"cookie":"sess=1"}""")
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE, season = 0, episode = 0)
        assertEquals("https://cdn.example/space-show.mpd", source.streamUrl)
        assertTrue(cap.topazBodies.single().contains(""""contentId":"mv-new""""), cap.topazBodies.single())
    }
    }

    @Test
    fun empty_title_terms_never_match_by_substring() { runBlocking {
        val net = replacing(
            "contentsearch/search.json",
            FetchResult(
                status = 200,
                bytes = """{"terms":[{"term_type":"movie","movie_content_id":"mv-blank","title":""}]}""".toByteArray(),
            ),
        )
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.MOVIE, season = 0, episode = 0)
        }
        assertTrue(failure.message!!.contains("has no match"), failure.message)
    }
    }


    @Test
    fun topaz_http_500_html_body_surfaces_verbatim_without_relogin() { runBlocking {
        val (net, cap) = capturing { call ->
            if (call == 1) FetchResult(
                status = 500,
                bytes = "<html>Topaz DownMarker</html>".toByteArray(),
            ) else null
        }
        val failure = assertFailsWith<IllegalStateException> {
            providerWith(net, """{"cookie":"sess=1","username":"viewer@example.com","password":"secret"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("500"), failure.message)
        assertTrue(failure.message!!.contains("Topaz DownMarker"), failure.message)
        assertEquals(0, cap.logins)
    }
    }

    @Test
    fun menu_http_500_surfaces_status_and_body() { runBlocking {
        val net = replacing(
            "menu.json",
            FetchResult(status = 500, bytes = "<html>Menu DownMarker</html>".toByteArray()),
        )
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("500"), failure.message)
        assertTrue(failure.message!!.contains("Menu DownMarker"), failure.message)
    }
    }

    @Test
    fun empty_terms_list_reports_no_match_with_the_count() { runBlocking {
        val net = replacing(
            "contentsearch/search.json",
            FetchResult(status = 200, bytes = """{"terms":[]}""".toByteArray()),
        )
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("terms: 0"), failure.message)
    }
    }

    @Test
    fun non_full_episode_item_is_skipped_for_an_eligible_match() { runBlocking {
        val net = replacing(
            "videos/section/",
            FetchResult(
                status = 200,
                bytes = """{"sectionItems":{"itemCount":2,"itemList":[
                  {"contentId":"ep-clip","seasonNum":"2","episodeNum":"3","title":"The Turn (clip)","fullEpisode":false,"status":"PREMIUM","mediaType":"Clip"},
                  {"contentId":"ep-s2e3","seasonNum":"2","episodeNum":"3","title":"The Turn","fullEpisode":true,"status":"PREMIUM","mediaType":"Full Episode"}
                ]}}""".toByteArray(),
            ),
        )
        val (counting, cap) = capturing { null }
        val merged = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                if ("irdeto-control/session-token.json" in url) return counting.fetch(url, method, headers, body)
                return net.fetch(url, method, headers, body)
            }
        }
        val source = providerOn(merged, """{"cookie":"sess=1"}""")
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("The Turn", source.title)
        assertTrue(cap.topazBodies.single().contains(""""contentId":"ep-s2e3""""), cap.topazBodies.single())
    }
    }

    @Test
    fun only_non_full_episode_match_throws_naming_that_item() { runBlocking {
        val net = replacing(
            "videos/section/",
            FetchResult(
                status = 200,
                bytes = """{"sectionItems":{"itemCount":1,"itemList":[
                  {"contentId":"ep-clip","seasonNum":"2","episodeNum":"3","title":"The Turn (clip)","fullEpisode":false,"status":"PREMIUM","mediaType":"Clip"}
                ]}}""".toByteArray(),
            ),
        )
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("non-full-episode"), failure.message)
        assertTrue(failure.message!!.contains("ep-clip"), failure.message)
        assertTrue(failure.message!!.contains("fullEpisode=false"), failure.message)
    }
    }

    @Test
    fun bonus_media_type_without_full_episode_or_status_is_ineligible() { runBlocking {
        val net = replacing(
            "videos/section/",
            FetchResult(
                status = 200,
                bytes = """{"sectionItems":{"itemCount":1,"itemList":[
                  {"contentId":"ep-bonus","seasonNum":"2","episodeNum":"3","title":"The Turn (bonus)","mediaType":"Bonus"}
                ]}}""".toByteArray(),
            ),
        )
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("non-full-episode"), failure.message)
        assertTrue(failure.message!!.contains("ep-bonus"), failure.message)
        assertTrue(failure.message!!.contains("mediaType=Bonus"), failure.message)
    }
    }

    @Test
    fun paging_budget_does_not_mask_a_pending_only_ineligible_match() { runBlocking {
        var sectionCalls = 0
        val base = bridge()
        val net = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult {
                if ("videos/section/" in url) {
                    sectionCalls++
                    val first = if (sectionCalls == 1) {
                        """{"contentId":"ep-clip","seasonNum":"2","episodeNum":"3","title":"The Turn (clip)","fullEpisode":false},"""
                    } else ""
                    val fillers = (1..50).joinToString(",") {
                        """{"contentId":"ep-x$it","seasonNum":"1","episodeNum":"$it","title":"Other $it"}"""
                    }
                    return FetchResult(
                        status = 200,
                        bytes = """{"sectionItems":{"itemCount":100000,"itemList":[$first$fillers]}}""".toByteArray(),
                    )
                }
                return base.fetch(url, method, headers, body)
            }
        }
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(failure.message!!.contains("non-full-episode"), failure.message)
        assertTrue(failure.message!!.contains("ep-clip"), failure.message)
        assertTrue(!failure.message!!.contains("paging budget"), failure.message)
    }
    }

    @Test
    fun unmatched_episode_reports_the_title_and_episode() { runBlocking {
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"cookie":"sess=1"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 9, episode = 9)
        }
        assertTrue(failure.message!!.contains("S9E9"), failure.message)
    }
    }

    // ---------- Stateful user-journey bridge ----------
    // A server with memory, not per-call stubs: it issues cookies on
    // login, only honours the currently-valid cookie on the session
    // Topaz endpoint, can expire that cookie server-side, counts wrong
    // passwords toward a lockout, and serves free content on the
    // anonymous Topaz endpoint the official app uses when logged out
    // (hb6 anonymous-session-token, chosen by login flag in c9l.f).
    private class StatefulJourneyBridge : NetworkBridge {
        var totalFetches = 0
        var logins = 0
        var topazCalls = 0
        var searches = 0
        var wrongAttempts = 0
        val topazUrls = mutableListOf<String>()
        val topazCookies = mutableListOf<String>()
        private var cookieGeneration = 0
        var validCookie = ""
            private set
        /** Near-expiry shape: success:true, no stream, isLoggedIn:false. */
        var topazNearExpiry = false

        fun expireCurrentCookie() {
            validCookie = ""
        }

        override suspend fun fetch(
            url: String,
            method: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): FetchResult {
            totalFetches++
            val bodyText = body?.toString(Charsets.UTF_8).orEmpty()
            return when {
                "apps/user/ip.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"success":true,"ip":"203.0.113.9","region":"US"}""".toByteArray(),
                )
                "auth/login.json" in url -> {
                    logins++
                    if ("j_password=secret" !in bodyText) {
                        wrongAttempts++
                        FetchResult(
                            status = 200,
                            bytes = """{"success":false,"maxLoginAttempts":${wrongAttempts >= 2},"errorCode":"INVALID_CREDENTIALS"}"""
                                .toByteArray(),
                        )
                    } else {
                        cookieGeneration++
                        validCookie = "sess=tok-$cookieGeneration; uid=7"
                        FetchResult(
                            status = 200,
                            bytes = """{"success":true}""".toByteArray(),
                            headers = mapOf(
                                "set-cookie" to listOf("sess=tok-$cookieGeneration; Path=/; HttpOnly", "uid=7; Path=/"),
                            ),
                        )
                    }
                }
                "contentsearch/search.json" in url -> {
                    searches++
                    FetchResult(
                        status = 200,
                        bytes = """
                            {"terms":[
                              {"term_type":"show","show_id":42,"title":"Space Show"},
                              {"term_type":"movie","movie_content_id":"mv-space","title":"Space Show: The Movie"}
                            ]}
                        """.trimIndent().toByteArray(),
                    )
                }
                "menu.json" in url -> FetchResult(
                    status = 200,
                    bytes = """{"showMenu":[{"links":[{"title":"Episodes","videoConfigUniqueName":"SHOW_LANDING_EPISODES"}]}]}""".toByteArray(),
                )
                "videos/config/" in url -> FetchResult(
                    status = 200,
                    bytes = """{"sectionIds":[7]}""".toByteArray(),
                )
                "videos/section/" in url -> if ("begin=100" in url) {
                    FetchResult(
                        status = 200,
                        bytes = """{"sectionItems":{"itemCount":101,"itemList":[{"contentId":"ep-s2e3","seasonNum":"2","episodeNum":"3","title":"The Turn"}]}}""".toByteArray(),
                    )
                } else {
                    val fillers = (1..100).joinToString(",") { n ->
                        """{"contentId":"ep-s1e$n","seasonNum":"1","episodeNum":"$n","title":"Episode $n"}"""
                    }
                    FetchResult(
                        status = 200,
                        bytes = """{"sectionItems":{"itemCount":101,"itemList":[$fillers]}}""".toByteArray(),
                    )
                }
                "irdeto-control/" in url -> {
                    topazCalls++
                    topazUrls += url
                    topazCookies += headers["Cookie"].orEmpty()
                    val contentId = Regex(""""contentId":"([^"]+)"""").find(bodyText)?.groupValues?.get(1).orEmpty()
                    val anonymous = "anonymous-session-token" in url
                    when {
                        // Free/clear title: the anonymous endpoint plays it with no account.
                        anonymous && contentId == "mv-space" -> FetchResult(
                            status = 200,
                            bytes = """{"success":true,"streamingUrl":"https://cdn.example/space-show.mpd","url":"https://lic.example/wv","ls_session":"anon-tok"}""".toByteArray(),
                        )
                        anonymous -> FetchResult(
                            status = 200,
                            bytes = """{"success":false,"isLoggedIn":false,"errors":"User is not logged in please log in."}""".toByteArray(),
                        )
                        headers["Cookie"] == validCookie && validCookie.isNotEmpty() -> FetchResult(
                            status = 200,
                            bytes = """{"success":true,"streamingUrl":"https://cdn.example/space-show.mpd","url":"https://lic.example/wv","ls_session":"tok-123"}""".toByteArray(),
                        )
                        topazNearExpiry -> FetchResult(
                            status = 200,
                            bytes = """{"success":true,"isLoggedIn":false,"streamingUrl":null,"ls_session":null,"url":null}""".toByteArray(),
                        )
                        else -> FetchResult(
                            status = 200,
                            bytes = """{"success":false,"isLoggedIn":false,"message":"session expired"}""".toByteArray(),
                        )
                    }
                }
                else -> FetchResult(status = 404, bytes = ByteArray(0))
            }
        }
    }

    private fun journeyProvider(
        bridge: StatefulJourneyBridge,
        config: String,
        onSaveConfig: (Map<String, String>) -> Unit = {},
    ) = JsStreamProvider(
        manifest = JsPluginManifest.parse(pluginSource()),
        displayName = "Paramount+",
        configJson = config,
        network = bridge,
        titleFor = { _, _ -> "Space Show" to 2024 },
        onSaveConfig = onSaveConfig,
    )

    @Test
    fun anonymous_free_movie_plays_via_anonymous_topaz_without_login() { runBlocking {
        val bridge = StatefulJourneyBridge()
        val source = journeyProvider(bridge, """{}""")
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE, season = 0, episode = 0)
        assertEquals("https://cdn.example/space-show.mpd", source.streamUrl)
        assertEquals(0, bridge.logins)
        assertEquals(1, bridge.topazCalls)
        assertTrue(bridge.topazUrls.single().contains("anonymous-session-token"), bridge.topazUrls.toString())
        assertEquals("", bridge.topazCookies.single())
    }
    }

    @Test
    fun wrong_password_names_invalid_credentials_burns_no_topaz_and_locks_out() { runBlocking {
        val bridge = StatefulJourneyBridge()
        val wrong = """{"username":"viewer@example.com","password":"wrong"}"""
        val first = assertFailsWith<IllegalStateException> { journeyProvider(bridge, wrong).login() }
        assertTrue(first.message!!.contains("invalid credentials"), first.message)
        assertTrue(first.message!!.contains("INVALID_CREDENTIALS"), first.message)
        assertEquals(0, bridge.topazCalls)
        assertEquals(0, bridge.searches)

        // The stateful server flags the repeated bad attempt as the
        // lockout; the plugin surfaces that text verbatim in meaning.
        val second = assertFailsWith<IllegalStateException> { journeyProvider(bridge, wrong).login() }
        assertTrue(second.message!!.contains("too many login attempts"), second.message)
        assertTrue(second.message!!.contains("try again later"), second.message)
        assertEquals(0, bridge.topazCalls)

        // A resolve with wrong credentials fails at the lazy sign-in,
        // before any catalogue or Topaz call is burned.
        val loginsBefore = bridge.logins
        val viaResolve = assertFailsWith<IllegalStateException> {
            journeyProvider(bridge, wrong).resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(
            viaResolve.message!!.contains("invalid credentials") ||
                viaResolve.message!!.contains("too many login attempts"),
            viaResolve.message,
        )
        assertEquals(loginsBefore + 1, bridge.logins)
        assertEquals(0, bridge.topazCalls)
        assertEquals(0, bridge.searches)
    }
    }

    @Test
    fun near_expiry_success_without_stream_relogs_in_once() { runBlocking {
        val bridge = StatefulJourneyBridge()
        bridge.topazNearExpiry = true
        val source = journeyProvider(
            bridge,
            """{"cookie":"sess=stale","username":"viewer@example.com","password":"secret"}""",
        ).resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("https://cdn.example/space-show.mpd", source.streamUrl)
        assertEquals(1, bridge.logins)
        assertEquals(2, bridge.topazCalls)
    }
    }

    @Test
    fun stateful_full_user_journey_within_fetch_budget() { runBlocking {
        val bridge = StatefulJourneyBridge()
        // Fresh import: only credentials, no session keys yet.
        val credsOnly = """{"username":"viewer@example.com","password":"secret"}"""
        val session = journeyProvider(bridge, credsOnly).login()
        assertEquals(setOf("cookie", "deviceId"), session.keys)
        assertEquals(bridge.validCookie, session["cookie"])
        assertTrue(session["deviceId"]!!.isNotBlank())
        assertEquals(1, bridge.logins)
        assertEquals(1, bridge.totalFetches)

        // Provider rebuilt from the merged config, as the host rebuilds
        // it per resolve: the persisted cookie plays with no new login.
        val merged = """{"username":"viewer@example.com","password":"secret","cookie":"${session["cookie"]}","deviceId":"${session["deviceId"]}"}"""
        var mark = bridge.totalFetches
        val movie = journeyProvider(bridge, merged)
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE, season = 0, episode = 0)
        assertEquals("Space Show: The Movie", movie.title)
        assertEquals(3, bridge.totalFetches - mark) // search + ip + Topaz
        assertEquals(1, bridge.logins)
        assertTrue(bridge.topazUrls.last().contains("session-token"), bridge.topazUrls.toString())

        mark = bridge.totalFetches
        val episode = journeyProvider(bridge, merged)
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("The Turn", episode.title)
        // search + menu + config + 2 section pages + ip + Topaz
        assertEquals(7, bridge.totalFetches - mark)
        assertEquals(1, bridge.logins)

        // Expired cookie: one re-login, a retried Topaz, and the fresh
        // cookie is reported for persistence.
        bridge.expireCurrentCookie()
        val saved = mutableListOf<Map<String, String>>()
        mark = bridge.totalFetches
        val recovered = journeyProvider(bridge, merged) { saved += it }
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("https://cdn.example/space-show.mpd", recovered.streamUrl)
        assertEquals(2, bridge.logins) // exactly one re-login in the whole journey so far
        // catalogue 5 + ip 1 + Topaz 2 + login 1
        assertEquals(9, bridge.totalFetches - mark)
        assertTrue(saved.any { it["cookie"] == bridge.validCookie }, saved.toString())
        assertTrue(bridge.validCookie != session["cookie"])

        // Sign-out as the host does it: session keys (cookie) cleared,
        // username/password and deviceId kept. Documented behaviour for
        // this plugin: a resolve then lazily re-logs in with the kept
        // credentials instead of failing - sign-out only fails once
        // there are neither a cookie nor credentials (next step).
        val signedOut = """{"username":"viewer@example.com","password":"secret","deviceId":"${session["deviceId"]}"}"""
        val afterSignOut = journeyProvider(bridge, signedOut)
            .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("https://cdn.example/space-show.mpd", afterSignOut.streamUrl)
        assertEquals(3, bridge.logins)

        // No cookie and no credentials: the anonymous journey. A paid
        // episode fails sign-in-first; no login is attempted.
        val anonFailure = assertFailsWith<IllegalStateException> {
            journeyProvider(bridge, """{"deviceId":"${session["deviceId"]}"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(anonFailure.message!!.lowercase().contains("log in"), anonFailure.message)
        assertEquals(3, bridge.logins)

        // Whole journey budget: login 1 + movie 3 + episode 7 +
        // expired 9 + signed-out 8 (catalogue 5 + ip + login + Topaz)
        // + anonymous 7 (catalogue 5 + ip + anonymous Topaz) = 35.
        assertTrue(bridge.totalFetches <= 40, "totalFetches=${bridge.totalFetches}")
    }
    }

    @Test
    fun anonymous_free_clear_reply_with_streaming_url_plays_without_login() { runBlocking {
        // Live 2026-12-06: a clear/trailer content id anonymously returns
        // success:true WITH streamingUrl (+daiParams, no ls_session/url).
        val net = replacing(
            "anonymous-session-token.json",
            FetchResult(
                status = 200,
                bytes = """{"success":true,"streamingUrl":"https://cdn.example/free.mpd","daiParams":{"daiCmsId":"2497752"},"rulesMatched":true,"documentId":"doc-free-1","playbackSessionId":"play-free-1"}"""
                    .toByteArray(),
            ),
        )
        val source = providerOn(net, """{}""")
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE, season = 0, episode = 0)
        assertEquals("https://cdn.example/free.mpd", source.streamUrl)
        assertEquals(null, source.drm?.headers?.get("Authorization"))
    }
    }

    @Test
    fun anonymous_paid_locked_success_without_stream_names_not_free_and_document() { runBlocking {
        // Live 2026-12-06: paid episodes (status=PREMIUM,
        // subscriptionLevel=PAID) anonymously return success:true with
        // ls_session+url but no streamingUrl.
        val net = replacing(
            "anonymous-session-token.json",
            FetchResult(
                status = 200,
                bytes = """{"success":true,"ls_session":"anon-tok","url":"https://lic.example/wv","documentId":"doc-paid-123","playbackSessionId":"play-paid-123"}"""
                    .toByteArray(),
            ),
        )
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{}""")
                .resolve(tmdbId = 42, mediaType = MediaType.MOVIE, season = 0, episode = 0)
        }
        assertTrue(failure.message!!.contains("this title is not free"), failure.message)
        assertTrue(failure.message!!.contains("success=true"), failure.message)
        assertTrue(failure.message!!.contains("doc-paid-123"), failure.message)
        assertTrue(failure.message!!.contains("no streamingUrl"), failure.message)
        assertTrue(failure.message!!.contains("subscribed Paramount+ account"), failure.message)
    }
    }

    @Test
    fun anonymous_success_only_document_shape_is_unrecognised_not_paid_locked() { runBlocking {
        // Live 2026-12-06: a show id as contentId anonymously returns
        // success:true with only documentId/playbackSessionId.
        val net = replacing(
            "anonymous-session-token.json",
            FetchResult(
                status = 200,
                bytes = """{"success":true,"documentId":"doc-unknown-456","playbackSessionId":"play-unknown-456"}"""
                    .toByteArray(),
            ),
        )
        val failure = assertFailsWith<IllegalStateException> {
            providerOn(net, """{}""")
                .resolve(tmdbId = 42, mediaType = MediaType.MOVIE, season = 0, episode = 0)
        }
        assertTrue(failure.message!!.contains("unrecognised success shape"), failure.message)
        assertTrue(failure.message!!.contains("doc-unknown-456"), failure.message)
        assertTrue(!failure.message!!.contains("this title is not free"), failure.message)
    }
    }

    @Test
    fun anonymous_paid_episode_fails_sign_in_first_without_login() { runBlocking {
        val bridge = StatefulJourneyBridge()
        val failure = assertFailsWith<IllegalStateException> {
            journeyProvider(bridge, """{}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        }
        assertTrue(
            failure.message!!.lowercase().contains("sign in") || failure.message!!.lowercase().contains("log in"),
            failure.message,
        )
        assertEquals(0, bridge.logins)
        assertEquals(1, bridge.topazCalls)
        assertTrue(bridge.topazUrls.single().contains("anonymous-session-token"), bridge.topazUrls.toString())
    }
    }

    @Test
    fun probe_with_stored_cookie_searches_only() { runBlocking {
        val result = provider("""{"cookie":"sess=1"}""").probe()
        assertTrue(result.ok, result.detail)
        assertEquals("search", result.stage)
    }
    }

    @Test
    fun probe_without_session_is_anonymous_ok() { runBlocking {
        val result = provider("{}").probe()
        assertTrue(result.ok, result.detail)
        assertEquals("search", result.stage)
    }
    }

    @Test
    fun probe_sign_in_persists_the_minted_cookie() { runBlocking {
        // Probe with only credentials signs in; that login must not be
        // discarded - the minted cookie is saved for the next call.
        val saved = mutableListOf<Map<String, String>>()
        val result = providerWith(
            bridge(),
            """{"username":"viewer@example.com","password":"secret"}""",
        ) { saved += it }.probe()
        assertTrue(result.ok, result.detail)
        assertTrue(saved.any { it["cookie"] == "sess=abc123; uid=7" }, saved.toString())
    }
    }

    @Test
    fun probe_with_dead_stored_cookie_is_not_ok_and_names_re_sign_in() { runBlocking {
        // Search answers anonymously, so a dead cookie must not read as
        // a healthy "stored session": login/status says isLoggedIn:false.
        val result = provider("""{"cookie":"sess=dead"}""").probe()
        assertTrue(!result.ok, result.detail)
        assertEquals("session", result.stage)
        assertTrue(result.detail.contains("sign in again"), result.detail)
    }
    }

}
