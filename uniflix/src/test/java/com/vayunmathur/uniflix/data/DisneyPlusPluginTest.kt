package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.MediaType
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** The shipped Disney+ plugin file, driven through the real JS engine with a stubbed network. */
class DisneyPlusPluginTest {

    private fun pluginSource(): String {
        val candidates = listOf(File("plugins/disneyplus.js"), File("uniflix/plugins/disneyplus.js"))
        val file = candidates.firstOrNull { it.isFile }
            ?: error("disneyplus.js not found from ${File(".").absolutePath}")
        return file.readText()
    }

    private class StubBridge(var exploreMiss: Boolean = false, var mixedSiteHits: Boolean = false, var hugeExplore: Boolean = false, var loginPayload: String? = null, var refreshRotated: Boolean = false, var tokenRegion: Boolean = false, var seriesIsMovie: Boolean = false, var switchProfileFails: Boolean = false, var mediaProfileMissing: Boolean = false, var refreshRegion: String? = null, var noProfiles: Boolean = false, var createDoesNotActivate: Boolean = false, var noStreamingToken: Boolean = false, var mediaPayload: String? = null, var exploreFailStatus: Int = 0, var exploreFailBody: String = "", var pagedEpisodes: Boolean = false, var unnumberedEpisodes: Boolean = false, var siteHitsUntitledFirst: Boolean = false, var siteHitsWrongKindOnly: Boolean = false, var containerEpisodes: Boolean = false, var emptyEpisodes: Boolean = false, var boundlessEpisodes: Boolean = false) : NetworkBridge {
        fun episodePagePayload(url: String): String {
            val page = Regex("page/(\\d+)").find(url)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val first = (page - 1) * 2 + 1
            return """{"meta":{"hits":60,"page_size":2,"offset":${(page - 1) * 2}},"items":[{"id":"ep-$first","title":"Episode $first","seasonNumber":1,"episodeNumber":$first},{"id":"ep-${first + 1}","title":"Episode ${first + 1}","seasonNumber":1,"episodeNumber":${first + 1}}]}"""
        }
        val urls = mutableListOf<String>()
        val bodies = mutableListOf<String>()
        val headersSeen = mutableListOf<Map<String, String>>()
        override suspend fun fetch(
            url: String,
            method: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): FetchResult {
            urls += url
            headersSeen += headers
            val text = body?.decodeToString() ?: ""
            bodies += text
            if ("explore.example" in url && exploreFailStatus != 0) {
                return FetchResult(status = exploreFailStatus, bytes = exploreFailBody.toByteArray())
            }
            val payload = when {
                "client-sdk-configs" in url ->
                    """{"commonValues":{"platformId":"android"},"services":{""" +
                        """"orchestration":{"client":{"endpoints":{"registerDevice":{"href":"https://orch.example/device/graphql","method":"POST","headers":{"Authorization":"Bearer {apiKey}"}},"exchangeDeviceGrantForAccessToken":{"href":"https://orch.example/device/graphql","method":"POST","headers":{"Authorization":"Bearer {apiKey}"}},"refreshToken":{"href":"https://orch.example/device/graphql","method":"POST","headers":{"Authorization":"Bearer {apiKey}"}},"query":{"href":"https://orch.example/public/graphql","method":"POST","headers":{"Authorization":"Bearer {accessToken}"}}}}},""" +
                        """"token":{"client":{"endpoints":{"exchange":{"href":"https://token.example/token","method":"POST"}}}},""" +
                        """"explore":{"client":{"endpoints":{"search":{"href":"https://explore.example/{version}/search","method":"GET","headers":{"Authorization":"Bearer {accessToken}"}}}}},""" +
                        """"content":{"client":{"endpoints":{"getSiteSearch":{"href":"https://content.example/sitesearch/{query}","method":"GET"},"getSearchResults":{"href":"https://content.example/svc/search/{partner}/version/{apiVersion}/region/{region}/audience/k-{kidsModeEnabled},l-true/maturity/{impliedMaturityRating}/language/{appLanguage}/queryType/{queryType}/pageSize/{pageSize}/query/{query}","method":"GET"},"getDmcSeasons":{"href":"https://content.example/seasons/{encodedSeriesId}","method":"GET"},"getDmcSeasonByNumber":{"href":"https://content.example/season-by-number/{encodedSeriesId}/{seasonNumber}","method":"GET"},"getDmcEpisodes":{"href":"https://content.example/episodes/{seasonId}/page/{page}","method":"GET"}}}},""" +
                        """"media":{"client":{"endpoints":{"mediaPayload":{"href":"https://media.example/v7/playback/{scenario}","method":"POST"}}},"extras":{"playbackEncryptionDefault":"ctr","mediaQualityDefault":"regular"}},""" +
                        """"drm":{"client":{"endpoints":{"widevineLicense":{"href":"https://lic.example/wv","method":"POST"}}}}}}"""
                "getSiteConfig" in url ->
                    """{"data":{"getSiteConfig":{"security":{"reCAPTCHA":{"enabled":false}}}}}"""
                "registerIdentityDevice" in text ->
                    """{"data":{"registerIdentityDevice":{"identityDevice":{"deviceId":"dev-1"},"grant":{"grantType":"device","assertion":"assert-1"}}}}"""
                "createProfile" in text && createDoesNotActivate ->
                    """{"data":{"createProfile":{"account":{"activeProfile":null,"profiles":[{"id":"prof-new"}]},"activeSession":{"sessionId":"sess-2"}}}}"""
                "createProfile" in text ->
                    """{"data":{"createProfile":{"account":{"activeProfile":{"id":"prof-new"},"profiles":[{"id":"prof-new"}]},"activeSession":{"sessionId":"sess-2"}}}}"""
                "switchProfile" in text && switchProfileFails ->
                    """{"errors":[{"message":"Profile switch failed","extensions":{"code":"PROFILE_SWITCH_FAILED"}}]}"""
                "switchProfile" in text ->
                    """{"data":{"switchProfile":{"account":{"activeProfile":{"id":"prof-1"}},"activeSession":{"sessionId":"sess-1"}}}}"""
                "query me" in text && noProfiles ->
                    """{"data":{"me":{"account":{"activeProfile":null,"profiles":[]}}}}"""
                "query me" in text ->
                    """{"data":{"me":{"account":{"activeProfile":null,"profiles":[{"id":"prof-2","attributes":{"isDefault":false}},{"id":"prof-1","attributes":{"isDefault":true}}]}}}}"""
                "token.example" in url && noStreamingToken ->
                    """{"token_type":"bearer","expires_in":3600}"""
                "token.example" in url ->
                    """{"access_token":"acct-tok","refresh_token":"acct-refresh","expires_in":3600,"token_type":"bearer"}"""
                "exchangeDeviceGrantForAccessToken" in text && noStreamingToken ->
                    """{"data":{"exchangeDeviceGrantForAccessToken":{"accepted":true}}}"""
                "exchangeDeviceGrantForAccessToken" in text ->
                    """{"data":{"exchangeDeviceGrantForAccessToken":{"accepted":true}},"extensions":{"sdk":{"token":{"accessToken":"dss-tok","refreshToken":"dss-refresh","expiresIn":3600}}}}"""
                "\"operationName\":\"registerDevice\"" in text ->
                    """{"data":{"registerDevice":{"__typename":"RegisterDeviceResult"}},"extensions":{"sdk":{"grant":{"device":{"assertion":"dss-assert","grantType":"urn:ietf:params:oauth:grant-type:jwt-bearer"}}}}}"""
                "\"operationName\":\"refreshToken\"" in text && refreshRotated ->
                    """{"data":{"refreshToken":{"activeSession":{"sessionId":"s-1"}}},"extensions":{"sdk":{"token":{"accessToken":"refreshed-tok","refreshToken":"rotated-refresh","expiresIn":3600}}}}"""
                "\"operationName\":\"refreshToken\"" in text ->
                    """{"data":{"refreshToken":{"activeSession":{"sessionId":"s-1"}}},"extensions":{"sdk":{"token":{"accessToken":"refreshed-tok","expiresIn":3600}}}}"""
                "mutation login" in text && loginPayload != null -> loginPayload!!
                "mutation login" in text ->
                    """{"data":{"login":{"tokens":{"idToken":"id-tok"},"oneIDToken":{"access_token":"one-tok","refresh_token":"one-refresh","ttl":3600}}}}"""
                "explore.example" in url && exploreMiss ->
                    """{"containers":[{"items":[]}]}"""
                "sitesearch" in url && siteHitsUntitledFirst ->
                    """{"data":{"disneysearch":{"hits":[{"hit":{"type":"DmcVideo","contentId":"cid-untitled","encodedSeriesId":"enc-untitled"}},{"hit":{"type":"DmcSeries","contentId":"cid-titled","encodedSeriesId":"enc-titled","texts":[{"default":"Other Title"}]}}]}}}"""
                "sitesearch" in url && siteHitsWrongKindOnly ->
                    """{"data":{"disneysearch":{"hits":[{"hit":{"type":"DmcSeries","contentId":"cid-series","encodedSeriesId":"enc-series","texts":[{"default":"Space Movie"}]}}]}}}"""
                "sitesearch" in url && mixedSiteHits ->
                    """{"data":{"disneysearch":{"hits":[{"hit":{"type":"DmcSeries","contentId":"cid-series","encodedSeriesId":"enc-series","texts":[{"default":"Space Movie"}]}},{"hit":{"type":"DmcVideo","contentId":"cid-movie","encodedSeriesId":"enc-movie","texts":[{"default":"Space Movie"}]}}]}}}"""
                "sitesearch" in url ->
                    """{"data":{"disneysearch":{"hits":[{"hit":{"type":"DmcSeries","contentId":"cid-9","encodedSeriesId":"enc-9","family":{"encodedFamilyId":"fam-9"}}}]}}}"""
                "explore.example" in url && hugeExplore -> {
                    val items = (1..6000).joinToString(",") { """{"id":"x-$it","title":"Other $it","type":"movie"}""" }
                    """{"containers":[{"items":[$items,{"id":"mv-1","title":"Space Movie","type":"movie"}]}]}"""
                }
                "explore.example" in url && seriesIsMovie ->
                    """{"containers":[{"items":[{"id":"mv-show","title":"Space Show","type":"movie"}]}]}"""
                "explore.example" in url ->
                    """{"containers":[{"items":[{"id":"mv-1","title":"Space Movie","type":"movie"},{"id":"sr-1","title":"Space Show","type":"series"},{"id":"mv-moana","title":"Moana","type":"movie"}]}]}"""
                "/seasons/" in url ->
                    """{"seasons":[{"id":"season-1","seasonNumber":1},{"id":"season-2","seasonNumber":2}]}"""
                "/season-by-number/" in url -> {
                    val n = url.substringAfterLast("/")
                    """{"seasonId":"season-$n"}"""
                }
                "/episodes/" in url && pagedEpisodes && "page/4" in url ->
                    """{"meta":{"hits":8,"page_size":2,"offset":6},"items":[{"id":"ep-7","title":"Episode 7","seasonNumber":1,"episodeNumber":7},{"id":"ep-8","title":"Episode 8","seasonNumber":1,"episodeNumber":8}]}"""
                "/episodes/" in url && pagedEpisodes && "page/3" in url ->
                    """{"meta":{"hits":8,"page_size":2,"offset":4},"items":[{"id":"ep-5","title":"Episode 5","seasonNumber":1,"episodeNumber":5},{"id":"ep-6","title":"Episode 6","seasonNumber":1,"episodeNumber":6}]}"""
                "/episodes/" in url && pagedEpisodes && "page/2" in url ->
                    """{"meta":{"hits":8,"page_size":2,"offset":2},"items":[{"id":"ep-3","title":"Episode 3","seasonNumber":1,"episodeNumber":3},{"id":"ep-4","title":"Episode 4","seasonNumber":1,"episodeNumber":4}]}"""
                "/episodes/" in url && pagedEpisodes ->
                    """{"meta":{"hits":8,"page_size":2,"offset":0},"items":[{"id":"ep-1","title":"Episode 1","seasonNumber":1,"episodeNumber":1},{"id":"ep-2","title":"Episode 2","seasonNumber":1,"episodeNumber":2}]}"""
                "/episodes/" in url && boundlessEpisodes -> episodePagePayload(url)
                "/episodes/" in url && emptyEpisodes ->
                    """{"meta":{"hits":0,"page_size":2,"offset":0},"items":[]}"""
                "/episodes/" in url && containerEpisodes && "page/2" in url ->
                    """{"meta":{"hits":3,"page_size":2,"offset":2},"items":[{"id":"ep-c3","title":"Episode 3","seasonNumber":1,"episodeNumber":3}]}"""
                "/episodes/" in url && containerEpisodes ->
                    """{"meta":{"hits":3,"page_size":2,"offset":0},"container":{"id":"set-1","title":"Season 1","items":[{"id":"ep-c1","title":"Episode 1","seasonNumber":1,"episodeNumber":1},{"id":"ep-c2","title":"Episode 2","seasonNumber":1,"episodeNumber":2}]}}"""
                "/episodes/" in url && unnumberedEpisodes ->
                    """{"items":[{"id":"ep-u1","title":"Unnumbered One"},{"id":"ep-u2","title":"Unnumbered Two"}]}"""
                "/episodes/" in url && "season-0" in url ->
                    """{"items":[{"id":"ep-01","title":"Special One","seasonNumber":0,"episodeNumber":1}]}"""
                "/episodes/" in url ->
                    """{"items":[{"id":"ep-21","title":"Second Season Opener","seasonNumber":2,"episodeNumber":1},{"id":"ep-22","mediaId":"ep-22","visuals":{"title":{"default":"Second"},"seasonNumber":"2","episodeNumber":"2"}}]}"""
                "media.example" in url && mediaProfileMissing ->
                    return FetchResult(status = 403, bytes = """{"error":"Profile not present"}""".toByteArray())
                "media.example" in url && mediaPayload != null -> mediaPayload!!
                "media.example" in url ->
                    """{"stream":{"sources":[{"complete":{"url":"https://cdn.example/disney.mpd"}}]}}"""
                else -> return FetchResult(status = 404, bytes = ByteArray(0))
            }
            val respHeaders = when {
                "token.example" in url && tokenRegion -> mapOf("x-bamtech-region" to listOf("GB"))
                refreshRegion != null && "\"operationName\":\"refreshToken\"" in text ->
                    mapOf("x-bamtech-region" to listOf(refreshRegion!!))
                else -> emptyMap()
            }
            return FetchResult(status = 200, bytes = payload.toByteArray(), headers = respHeaders)
        }
    }

    private fun provider(
        bridge: StubBridge,
        config: String,
        onSaveConfig: ((Map<String, String>) -> Unit)? = null,
    ) = JsStreamProvider(
        manifest = JsPluginManifest.parse(pluginSource()),
        displayName = "Disney+",
        configJson = config,
        network = bridge,
        onSaveConfig = onSaveConfig,
        titleFor = { _, type -> if (type == MediaType.TV) "Space Show" to 2024 else "Space Movie" to 2024 },
    )

    @Test
    fun login_returns_account_token_after_device_exchange() { runBlocking {
        val bridge = StubBridge()
        val session = provider(bridge, """{"username":"viewer@example.com","password":"secret"}""").login()
        assertEquals("acct-tok", session["accessToken"])
        assertEquals("dev-1", session["deviceId"])
        assertEquals("dss-assert", session["deviceAssertion"])
        // Profile selection: no active profile in the account stub, so
        // the default profile is switched and its id stored.
        assertEquals("prof-1", session["profileId"])
        assertTrue(bridge.bodies.any { "\"profileId\":\"prof-1\"" in it && "switchProfile" in it }, bridge.bodies.toString())
        // Bootstrap must be the verified live URL shape (v7.0 config, DSS client id, google/handset/prod).
        assertTrue(bridge.urls.any { it == "https://client-sdk-configs.bamgrid.com/bam-sdk/v7.0/disney-svod-3d9324fc/android/v27.0.0/google/handset/prod.json" }, bridge.urls.toString())
        // DSS exchange input is exactly {deviceGrant: assertion}.
        assertTrue(bridge.bodies.any { "\"deviceGrant\":\"dss-assert\"" in it }, bridge.bodies.toString())
        // Identity language preference is the BCP-47 tag the app sends
        // (Language.EN_US code "en-US"); "en_US" is rejected live with
        // GuestController INVALID_VALUE and data:null.
        assertTrue(
            bridge.headersSeen.any { it["x-disney-identity-language-preference"] == "en-US" },
            bridge.headersSeen.toString(),
        )
        assertTrue(bridge.headersSeen.none { it["x-disney-identity-language-preference"] == "en_US" })
    }
    }

    @Test
    fun login_without_streaming_token_throws_named_error_and_returns_no_session() { runBlocking {
        // Edge exchange returns no access_token and the DSS device
        // grant yields none either: only the MyDisney identity token
        // remains, which must never be stored as the streaming
        // accessToken (the host would show Signed in for a session
        // whose playback calls all fail).
        val bridge = StubBridge(noStreamingToken = true)
        val saved = mutableListOf<Map<String, String>>()
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, """{"username":"viewer@example.com","password":"secret"}""", onSaveConfig = { saved += it }).login()
        }
        assertTrue(failure.message!!.contains("token exchange returned no streaming access token"), failure.message)
        assertTrue(failure.message!!.contains("identity token only"), failure.message)
        assertTrue(saved.isEmpty(), saved.toString())
        // No profile, content or media call may follow the failed exchange.
        assertTrue(bridge.bodies.none { "query me" in it || "switchProfile" in it }, bridge.bodies.toString())
        assertTrue(bridge.urls.none { "explore.example" in it || "media.example" in it }, bridge.urls.toString())
    }
    }

    @Test
    fun login_invalid_credentials_maps_to_named_error() { runBlocking {
        val bridge = StubBridge(loginPayload = """{"errors":[{"message":"Invalid credentials","extensions":{"code":"INVALID_VALUE","inputName":"password"}}]}""")
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, """{"username":"viewer@example.com","password":"secret"}""").login()
        }
        assertTrue(failure.message!!.contains("email or password is incorrect"), failure.message)
        assertTrue(!failure.message!!.contains("extensions"), failure.message)
    }
    }

    @Test
    fun login_blocked_account_maps_to_named_error() { runBlocking {
        val bridge = StubBridge(loginPayload = """{"errors":[{"message":"Account blocked","extensions":{"code":"IDENTITY_BLOCKED"}}]}""")
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, """{"username":"viewer@example.com","password":"secret"}""").login()
        }
        assertTrue(failure.message!!.contains("blocked or locked"), failure.message)
    }
    }

    @Test
    fun login_pending_otp_partial_cannot_complete() { runBlocking {
        val bridge = StubBridge(loginPayload = """{"data":{"login":{"user":{"keys":{"identityId":"i1"}},"pendingOIDCCompletion":{"interactionToken":"tok"}}}}""")
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, """{"username":"viewer@example.com","password":"secret"}""").login()
        }
        assertTrue(failure.message!!.contains("cannot complete"), failure.message)
    }
    }

    @Test
    fun login_partial_data_with_token_wins_over_errors() { runBlocking {
        val bridge = StubBridge(loginPayload = """{"data":{"login":{"tokens":{"idToken":"id-tok"},"oneIDToken":{"access_token":"one-tok","refresh_token":"one-refresh","ttl":3600}}},"errors":[{"message":"nonfatal warning","extensions":{"code":"SOME_WARNING"}}]}""")
        val session = provider(bridge, """{"username":"viewer@example.com","password":"secret"}""").login()
        assertEquals("acct-tok", session["accessToken"])
    }
    }

    @Test
    fun refresh_uses_dss_refresh_token_mutation() { runBlocking {
        val bridge = StubBridge()
        val source = provider(bridge, """{"accessToken":"old-tok","refreshToken":"dss-refresh","expiresAt":1}""")
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/disney.mpd", source.streamUrl)
        assertTrue(bridge.bodies.any { "\"operationName\":\"refreshToken\"" in it })
    }
    }

    @Test
    fun region_is_sent_on_edge_calls() { runBlocking {
        val bridge = StubBridge()
        provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999,"region":"CA"}""")
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertTrue(bridge.headersSeen.any { it["x-bamtech-region"] == "CA" }, bridge.headersSeen.toString())
    }
    }

    @Test
    fun token_region_header_is_stored_at_login() { runBlocking {
        val bridge = StubBridge(tokenRegion = true)
        val session = provider(bridge, """{"username":"viewer@example.com","password":"secret"}""").login()
        assertEquals("GB", session["region"])
    }
    }

    @Test
    fun numeric_expires_at_is_not_treated_as_expired() { runBlocking {
        val bridge = StubBridge()
        val source = provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/disney.mpd", source.streamUrl)
        assertTrue(bridge.bodies.none { "\"operationName\":\"refreshToken\"" in it }, bridge.bodies.toString())
    }
    }

    @Test
    fun garbage_expires_at_triggers_refresh() { runBlocking {
        val bridge = StubBridge()
        val source = provider(bridge, """{"accessToken":"old-tok","refreshToken":"dss-refresh","expiresAt":"soon"}""")
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/disney.mpd", source.streamUrl)
        assertTrue(bridge.bodies.any { "\"operationName\":\"refreshToken\"" in it }, bridge.bodies.toString())
    }
    }

    @Test
    fun refresh_rotates_refresh_token_into_saved_session() { runBlocking {
        val bridge = StubBridge(refreshRotated = true)
        val saved = mutableListOf<Map<String, String>>()
        provider(bridge, """{"accessToken":"old-tok","refreshToken":"dss-refresh","expiresAt":1}""", onSaveConfig = { saved += it })
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertTrue(saved.any { it["refreshToken"] == "rotated-refresh" }, saved.toString())
    }
    }

    @Test
    fun resolves_movie_to_dash_and_widevine() { runBlocking {
        val bridge = StubBridge()
        val source = provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/disney.mpd", source.streamUrl)
        assertEquals("https://lic.example/wv", source.drm?.licenseUrl)
        assertEquals("Bearer dss-tok", source.drm?.headers?.get("Authorization"))
        // Media URL carries the ctr-regular scenario from bootstrap extras.
        assertTrue(bridge.urls.any { it == "https://media.example/v7/playback/ctr-regular" }, bridge.urls.toString())
        // Explore search uses the app serialization: flat query params
        // (each variables/exploreParams entry its own param, no context param).
        assertTrue(bridge.urls.any { it.startsWith("https://explore.example/v1.0/search?queryText=") && "context=" !in it }, bridge.urls.toString())
        // Playback selection carries the content id as playbackId, with no contentIdentifier field.
        assertTrue(bridge.bodies.any { "\"playbackId\":\"mv-1\"" in it && "contentIdentifier" !in it }, bridge.bodies.toString())
        // Serializer-true body: required attributes/tracking only, no
        // invented consent (adTracking) or optional payload fields.
        assertTrue(
            bridge.bodies.any {
                "\"assetInsertionStrategies\":{\"point\":\"NONE\",\"range\":\"NONE\"}" in it &&
                    "\"playbackSessionId\"" in it && "adTracking" !in it && "allowedCreatives" !in it
            },
            bridge.bodies.toString(),
        )
    }
    }

    @Test
    fun stream_url_uses_minimum_priority_source_not_first_zero() { runBlocking {
        // OnlineMediaItemPlaylist's CDN priority is the minimum over
        // the complete sources (missing priority defaults to 0):
        // priorities 5 and 2 -> the 2 wins, even though neither is 0
        // and a priority-5 source comes first.
        val payload = """{"stream":{"sources":[{"priority":5,"complete":{"url":"https://cdn.example/p5.mpd"}},{"priority":2,"complete":{"url":"https://cdn.example/p2.mpd"}}]}}"""
        val bridge = StubBridge(mediaPayload = payload)
        val source = provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/p2.mpd", source.streamUrl)
    }
    }

    @Test
    fun stream_url_uses_priority_source_and_preserves_split_query_params() { runBlocking {
        // Shaped like the jadx models (SourceInfo{priority, slide,
        // complete}, UrlInfo{base, path, queryParams, url}): the
        // priority-0 complete source wins over an earlier slide-only /
        // lower-priority source, and its split URL is rebuilt with the
        // signing query string intact (UrlInfo.toCompleteUrl).
        val payload = """{"stream":{"sources":[{"priority":2,"slide":{"url":"https://cdn.example/slide.mpd"},"complete":{"url":"https://cdn.example/low.mpd"}},{"priority":0,"complete":{"base":"https://cdn.example/","path":"main.mpd","queryParams":"?sig=abc&exp=123"}}]}}"""
        val bridge = StubBridge(mediaPayload = payload)
        val source = provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/main.mpd?sig=abc&exp=123", source.streamUrl)
    }
    }

    @Test
    fun explore_server_error_surfaces_verbatim_without_site_fallback() { runBlocking {
        // A 5xx from explore is not one of the probed anonymous-session
        // shapes: a signed-in session must see it, not silently degrade
        // to site search and possibly play the wrong title.
        val bridge = StubBridge(exploreFailStatus = 500, exploreFailBody = """{"errors":[{"code":"internal","description":"explore backend down"}]}""")
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
                .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("(500)"), failure.message)
        assertTrue(failure.message!!.contains("explore backend down"), failure.message)
        assertTrue(bridge.urls.none { "sitesearch" in it || "svc/search" in it }, bridge.urls.toString())
    }
    }

    @Test
    fun explore_5xx_mentioning_invalid_request_does_not_fall_through() { runBlocking {
        // Status is parsed structurally: a 503 whose body happens to
        // contain the invalid-request string is not the probed 400
        // anonymous shape and must surface, not fall through.
        val bridge = StubBridge(exploreFailStatus = 503, exploreFailBody = """{"errors":[{"code":"invalid-request","description":"backend unavailable"}]}""")
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
                .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("(503)"), failure.message)
        assertTrue(bridge.urls.none { "sitesearch" in it || "svc/search" in it }, bridge.urls.toString())
    }
    }

    @Test
    fun explore_anonymous_rejection_falls_through_to_site_search_with_session_region() { runBlocking {
        // The probed anonymous shape (400 invalid-request) still falls
        // through, and the search carries the session region instead
        // of defaulting to US.
        val bridge = StubBridge(
            exploreFailStatus = 400,
            exploreFailBody = """{"errors":[{"code":"invalid-request","description":"The request was malformed or invalid."}]}""",
        )
        val source = provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999,"region":"CA"}""")
            .resolve(tmdbId = 44, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/disney.mpd", source.streamUrl)
        assertTrue(bridge.urls.any { "explore.example" in it && "region=CA" in it }, bridge.urls.toString())
        assertTrue(bridge.urls.any { "sitesearch" in it }, bridge.urls.toString())
        assertTrue(bridge.bodies.any { "\"playbackId\":\"cid-9\"" in it }, bridge.bodies.toString())
    }
    }

    @Test
    fun second_explore_shape_carries_session_region() { runBlocking {
        // Both explore shapes are attempted on a miss; the nested-
        // variables shape must carry the session region too (it was
        // the one stage that silently searched the US catalog).
        val bridge = StubBridge(exploreMiss = true)
        provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999,"region":"CA"}""")
            .resolve(tmdbId = 44, mediaType = MediaType.MOVIE)
        val flat = bridge.urls.first { "explore.example" in it && "queryText=" in it }
        assertTrue("region=CA" in flat, flat)
        val nested = bridge.urls.first { "explore.example" in it && "variables=" in it }
        assertTrue("%22region%22%3A%22CA%22" in nested, nested)
    }
    }

    @Test
    fun untitled_kind_match_before_titled_hits_is_not_a_stand_in() { runBlocking {
        // All hits are evaluated for title text: an untitled
        // kind-matching hit must not stand in when a later hit
        // carries a (non-matching) title.
        val bridge = StubBridge(exploreMiss = true, siteHitsUntitledFirst = true)
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
                .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("has no match"), failure.message)
        assertTrue(bridge.bodies.none { "cid-untitled" in it }, bridge.bodies.toString())
    }
    }

    @Test
    fun wrong_kind_exact_title_hit_is_not_promoted_at_site_stage() { runBlocking {
        // walkFind's fallback is an exact-title hit of the wrong
        // kind (a series for a movie request): the site stage must
        // not promote it over the stand-in guard.
        val bridge = StubBridge(exploreMiss = true, siteHitsWrongKindOnly = true)
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
                .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("has no match"), failure.message)
        assertTrue(bridge.bodies.none { "cid-series" in it }, bridge.bodies.toString())
    }
    }

    @Test
    fun site_search_fallback_uses_top_hit_ids() { runBlocking {
        val bridge = StubBridge(exploreMiss = true)
        val source = provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
            .resolve(tmdbId = 44, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/disney.mpd", source.streamUrl)
        assertTrue(bridge.bodies.any { "\"playbackId\":\"cid-9\"" in it }, bridge.bodies.toString())
    }
    }

    @Test
    fun resolves_series_episode_by_season_and_episode() { runBlocking {
        val bridge = StubBridge()
        val source = provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
            .resolve(tmdbId = 43, mediaType = MediaType.TV, season = 2, episode = 2)
        assertEquals("https://cdn.example/disney.mpd", source.streamUrl)
        assertEquals("Second", source.title)
        assertTrue(bridge.bodies.any { "\"playbackId\":\"ep-22\"" in it }, bridge.bodies.toString())
    }
    }

    @Test
    fun bootstrap_without_services_is_named_error() { runBlocking {
        val bridge = StubBridge()
        val cfg = """{"accessToken":"dss-tok","expiresAt":9999999999999,"configJson":"{\"foo\":1}"}"""
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, cfg).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("bootstrap config has no services"), failure.message)
    }
    }

    @Test
    fun missing_bootstrap_endpoint_key_is_named_error_not_substitution() { runBlocking {
        // Bootstrap rotation renamed the licence endpoint: the app
        // throws missing.url.from.config instead of substituting
        // another endpoint, and the plugin must do the same rather
        // than hand the player some other href as the licence URL.
        val bridge = StubBridge()
        val doc = """{"services":{"explore":{"client":{"endpoints":{"search":{"href":"https://explore.example/{version}/search"}}}},"media":{"client":{"endpoints":{"mediaPayload":{"href":"https://media.example/v7/playback/{scenario}"}}}},"drm":{"client":{"endpoints":{"widevineLicenseRenamed":{"href":"https://lic.example/renamed"}}}}}}"""
        val cfgJson = """{"accessToken":"dss-tok","expiresAt":9999999999999,"configJson":"${doc.replace("\\", "\\\\").replace("\"", "\\\"")}"}"""
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, cfgJson).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("drm.widevineLicense"), failure.message)
        assertTrue(failure.message!!.contains("missing.url.from.config"), failure.message)
    }
    }

    @Test
    fun hrefless_widevine_endpoint_throws_instead_of_empty_license_url() { runBlocking {
        // A present-but-hrefless licence endpoint must never produce
        // licenseUrl:"" (the host maps that to no DRM and would hand
        // the encrypted stream to the player in the clear).
        val bridge = StubBridge()
        val doc = """{"services":{"explore":{"client":{"endpoints":{"search":{"href":"https://explore.example/{version}/search"}}}},"media":{"client":{"endpoints":{"mediaPayload":{"href":"https://media.example/v7/playback/{scenario}"}}}},"drm":{"client":{"endpoints":{"widevineLicense":{"href":""}}}}}}"""
        val cfgJson = """{"accessToken":"dss-tok","expiresAt":9999999999999,"configJson":"${doc.replace("\\", "\\\\").replace("\"", "\\\"")}"}"""
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, cfgJson).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("drm.widevineLicense"), failure.message)
        assertTrue(failure.message!!.contains("missing.url.from.config"), failure.message)
    }
    }

    @Test
    fun empty_explore_href_throws_instead_of_skipping_to_site_search() { runBlocking {
        val bridge = StubBridge()
        val doc = """{"services":{"explore":{"client":{"endpoints":{"search":{"href":""}}}},"content":{"client":{"endpoints":{"getSiteSearch":{"href":"https://content.example/sitesearch/{query}"},"getSearchResults":{"href":"https://content.example/search-results/{query}"}}}},"media":{"client":{"endpoints":{"mediaPayload":{"href":"https://media.example/v7/playback/{scenario}"}}}},"drm":{"client":{"endpoints":{"widevineLicense":{"href":"https://lic.example/wv"}}}}}}"""
        val cfgJson = """{"accessToken":"dss-tok","expiresAt":9999999999999,"configJson":"${doc.replace("\\", "\\\\").replace("\"", "\\\"")}"}"""
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, cfgJson).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("explore.search"), failure.message)
        assertTrue(failure.message!!.contains("missing.url.from.config"), failure.message)
        assertTrue(bridge.urls.none { "sitesearch" in it }, bridge.urls.toString())
    }
    }

    @Test
    fun unknown_href_placeholder_is_named_error() { runBlocking {
        val bridge = StubBridge()
        val doc = """{"services":{"explore":{"client":{"endpoints":{"search":{"href":"https://explore.example/{version}/search"}}}},"media":{"client":{"endpoints":{"mediaPayload":{"href":"https://media.example/v7/playback/{scenario}/{bogus}"}}}},"drm":{"client":{"endpoints":{"widevineLicense":{"href":"https://lic.example/wv"}}}}}}"""
        val cfgJson = """{"accessToken":"dss-tok","expiresAt":9999999999999,"configJson":"${doc.replace("\\", "\\\\").replace("\"", "\\\"")}"}"""
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, cfgJson).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("{bogus}"), failure.message)
    }
    }

    @Test
    fun huge_search_response_is_capped() { runBlocking {
        val bridge = StubBridge(hugeExplore = true)
        val doc = """{"services":{"explore":{"client":{"endpoints":{"search":{"href":"https://explore.example/{version}/search"}}}},"content":{"client":{"endpoints":{"getSiteSearch":{"href":"https://content.example/site-search/{query}"},"getSearchResults":{"href":"https://content.example/search-results/{query}"}}}},"media":{"client":{"endpoints":{"mediaPayload":{"href":"https://media.example/v7/playback/{scenario}"}}}},"drm":{"client":{"endpoints":{"widevineLicense":{"href":"https://lic.example/wv"}}}}}}"""
        val cfgJson = """{"accessToken":"dss-tok","expiresAt":9999999999999,"configJson":"${doc.replace("\\", "\\\\").replace("\"", "\\\"")}"}"""
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, cfgJson).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("scan cap"), failure.message)
    }
    }

    @Test
    fun resolves_season_zero_special() { runBlocking {
        val bridge = StubBridge()
        val source = provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
            .resolve(tmdbId = 43, mediaType = MediaType.TV, season = 0, episode = 1)
        assertEquals("https://cdn.example/disney.mpd", source.streamUrl)
        assertEquals("Special One", source.title)
        assertTrue(bridge.bodies.any { "\"playbackId\":\"ep-01\"" in it }, bridge.bodies.toString())
    }
    }

    @Test
    fun episode_beyond_third_page_is_found_via_paging_metadata() { runBlocking {
        // meta{hits:8, page_size:2}: E7 lives on page 4, past the old
        // fixed 3-page cap. The plugin must keep paging until the
        // reported total has been seen.
        val bridge = StubBridge(pagedEpisodes = true)
        val source = provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
            .resolve(tmdbId = 43, mediaType = MediaType.TV, season = 1, episode = 7)
        assertEquals("https://cdn.example/disney.mpd", source.streamUrl)
        assertEquals("Episode 7", source.title)
        assertTrue(bridge.bodies.any { "\"playbackId\":\"ep-7\"" in it }, bridge.bodies.toString())
        assertTrue(bridge.urls.any { "page/4" in it }, bridge.urls.toString())
    }
    }

    @Test
    fun container_wrappers_are_not_counted_against_episode_total() { runBlocking {
        // hits=3 but page 1 carries a container (id+title) around
        // episodes 1-2: counting the wrapper would stop paging early
        // and lose E3 on page 2.
        val bridge = StubBridge(containerEpisodes = true)
        val source = provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
            .resolve(tmdbId = 43, mediaType = MediaType.TV, season = 1, episode = 3)
        assertEquals("Episode 3", source.title)
        assertTrue(bridge.bodies.any { "\"playbackId\":\"ep-c3\"" in it }, bridge.bodies.toString())
    }
    }

    @Test
    fun empty_episode_page_names_error_instead_of_playing_series_as_movie() { runBlocking {
        val bridge = StubBridge(emptyEpisodes = true)
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
                .resolve(tmdbId = 43, mediaType = MediaType.TV, season = 1, episode = 1)
        }
        assertTrue(failure.message!!.contains("no episodes"), failure.message)
        assertTrue(bridge.urls.none { "media.example" in it }, bridge.urls.toString())
    }
    }

    @Test
    fun episode_paging_names_the_page_safety_bound_when_hit() { runBlocking {
        // hits=60 at page_size 2 needs 30 pages; the 20-page bound
        // must be named, not silently truncate to the wrong episode.
        val bridge = StubBridge(boundlessEpisodes = true)
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
                .resolve(tmdbId = 43, mediaType = MediaType.TV, season = 1, episode = 59)
        }
        assertTrue(failure.message!!.contains("20-page"), failure.message)
        assertTrue(failure.message!!.contains("bound"), failure.message)
    }
    }

    @Test
    fun unnumbered_episodes_name_the_ambiguity_instead_of_playing_first() { runBlocking {
        val bridge = StubBridge(unnumberedEpisodes = true)
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
                .resolve(tmdbId = 43, mediaType = MediaType.TV, season = 1, episode = 2)
        }
        assertTrue(failure.message!!.contains("no episode numbers"), failure.message)
        assertTrue(failure.message!!.contains("cannot be picked"), failure.message)
    }
    }

    @Test
    fun missing_episode_number_is_named_error_not_first_episode() { runBlocking {
        val bridge = StubBridge()
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
                .resolve(tmdbId = 43, mediaType = MediaType.TV, season = 2, episode = 9)
        }
        assertTrue(failure.message!!.contains("S2E9"), failure.message)
    }
    }

    @Test
    fun movie_typed_series_page_plays_as_movie() { runBlocking {
        val bridge = StubBridge(seriesIsMovie = true)
        val source = provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
            .resolve(tmdbId = 43, mediaType = MediaType.TV, season = 1, episode = 1)
        assertEquals("https://cdn.example/disney.mpd", source.streamUrl)
        assertTrue(bridge.bodies.any { "\"playbackId\":\"mv-show\"" in it }, bridge.bodies.toString())
        assertTrue(bridge.urls.none { "/episodes/" in it }, bridge.urls.toString())
    }
    }

    @Test
    fun end_to_end_series_resolve_follows_canonical_call_order() { runBlocking {
        // One resolve with only credentials drives the whole chain in a
        // single JS call: login steps, profile switch, then content.
        val bridge = StubBridge()
        val source = provider(bridge, """{"username":"viewer@example.com","password":"secret"}""")
            .resolve(tmdbId = 43, mediaType = MediaType.TV, season = 2, episode = 2)
        assertEquals("https://cdn.example/disney.mpd", source.streamUrl)
        assertEquals("Second", source.title)
        val labels = bridge.urls.indices.map { i ->
            val url = bridge.urls[i]
            val body = bridge.bodies[i]
            when {
                "client-sdk-configs" in url -> "bootstrap"
                "getSiteConfig" in url -> "site-config"
                "registerIdentityDevice" in body -> "registerIdentityDevice"
                "mutation login" in body -> "login"
                "token.example" in url -> "edge-token"
                "\"operationName\":\"registerDevice\"" in body -> "dss-register"
                "exchangeDeviceGrantForAccessToken" in body -> "dss-exchange"
                "query me" in body -> "me"
                "switchProfile" in body -> "switchProfile"
                "explore.example" in url -> "search"
                "season-by-number" in url -> "season"
                "/episodes/" in url -> "episodes"
                "media.example" in url -> "media"
                else -> "other:$url"
            }
        }
        assertEquals(
            listOf(
                "bootstrap", "site-config", "registerIdentityDevice", "login",
                "edge-token", "dss-register", "dss-exchange", "me", "switchProfile",
                "search", "season", "episodes", "media",
            ),
            labels,
        )
        // The edge account token wins over the DSS device token.
        assertTrue(bridge.bodies.any { "\"playbackId\":\"ep-22\"" in it }, bridge.bodies.toString())
    }
    }

    @Test
    fun v010_config_loads_and_resolves_without_login() { runBlocking {
        // v0.1.0-era persisted config: only the old field set, with
        // expiresAt as a JSON number and no username/password/profileId.
        val bridge = StubBridge()
        val doc = """{"services":{"explore":{"client":{"endpoints":{"search":{"href":"https://explore.example/{version}/search"}}}},"media":{"client":{"endpoints":{"mediaPayload":{"href":"https://media.example/v7/playback/{scenario}"}}},"extras":{"playbackEncryptionDefault":"ctr","mediaQualityDefault":"regular"}},"drm":{"client":{"endpoints":{"widevineLicense":{"href":"https://lic.example/wv"}}}}}}"""
        val cfg = """{"accessToken":"old-tok","refreshToken":"old-refresh","deviceId":"old-dev","deviceAssertion":"old-assert","apiKey":"old-key","configJson":"${doc.replace("\\", "\\\\").replace("\"", "\\\"")}","expiresAt":9999999999999}"""
        val source = provider(bridge, cfg).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/disney.mpd", source.streamUrl)
        assertEquals("Bearer old-tok", source.drm?.headers?.get("Authorization"))
        // No bootstrap fetch (stored configJson), no identity/DSS login
        // or refresh calls at all.
        assertTrue(bridge.urls.none { "client-sdk-configs" in it || "login.disney.com" in it }, bridge.urls.toString())
        assertTrue(
            bridge.bodies.none {
                "mutation login" in it || "registerIdentityDevice" in it ||
                    "\"operationName\":\"refreshToken\"" in it || "\"operationName\":\"registerDevice\"" in it
            },
            bridge.bodies.toString(),
        )
        assertTrue(bridge.headersSeen.any { it["x-dss-client-api-key"] == "old-key" }, bridge.headersSeen.toString())
    }
    }

    private fun configJsonOf(values: Map<String, String>): String =
        values.entries.joinToString(",", "{", "}") { (k, v) ->
            "\"$k\":\"${v.replace("\\", "\\\\").replace("\"", "\\\"")}\""
        }

    @Test
    fun journey_cold_login_profile_movie_series_refresh_rotation_and_profile_missing() { runBlocking {
        // Cold login -> profile switch.
        val loginBridge = StubBridge()
        val session = provider(loginBridge, """{"username":"viewer@example.com","password":"secret"}""").login()
        assertEquals("prof-1", session["profileId"])
        assertEquals("acct-tok", session["accessToken"])
        val sessionConfig = configJsonOf(session + mapOf("username" to "viewer@example.com", "password" to "secret"))
        // Movie resolve from the persisted session.
        val movieBridge = StubBridge()
        val movie = provider(movieBridge, sessionConfig).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/disney.mpd", movie.streamUrl)
        // Series episode resolve from the same session.
        val seriesBridge = StubBridge()
        val episode = provider(seriesBridge, sessionConfig).resolve(tmdbId = 43, mediaType = MediaType.TV, season = 2, episode = 2)
        assertEquals("Second", episode.title)
        assertTrue(seriesBridge.bodies.any { "\"playbackId\":\"ep-22\"" in it }, seriesBridge.bodies.toString())
        // Token past its last-10% refresh deadline -> refresh mutation,
        // rotated refresh token persisted via the session save.
        val refreshBridge = StubBridge(refreshRotated = true)
        val saved = mutableListOf<Map<String, String>>()
        val expiredConfig = configJsonOf(session + mapOf("expiresAt" to "1", "refreshToken" to "dss-refresh"))
        val refreshed = provider(refreshBridge, expiredConfig, onSaveConfig = { saved += it })
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/disney.mpd", refreshed.streamUrl)
        assertTrue(refreshBridge.bodies.any { "\"operationName\":\"refreshToken\"" in it }, refreshBridge.bodies.toString())
        assertTrue(saved.any { it["refreshToken"] == "rotated-refresh" && it["accessToken"] == "refreshed-tok" }, saved.toString())
        assertTrue(
            refreshBridge.headersSeen.zip(refreshBridge.urls).any { (h, u) -> "media.example" in u && h["Authorization"] == "Bearer refreshed-tok" },
            refreshBridge.headersSeen.toString(),
        )
        // Profile switch failure leaves no profile, and the media 403
        // that follows surfaces as a named profile error, not a raw 403.
        val failBridge = StubBridge(switchProfileFails = true)
        val failedSession = provider(failBridge, """{"username":"viewer@example.com","password":"secret"}""").login()
        assertEquals("", failedSession["profileId"] ?: "", failedSession.toString())
        val mediaBridge = StubBridge(mediaProfileMissing = true)
        val failure = assertFailsWith<IllegalStateException> {
            provider(mediaBridge, configJsonOf(failedSession)).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        }
        assertTrue(failure.message!!.contains("active profile", ignoreCase = true), failure.message)
        assertTrue(failure.message!!.contains("Profile not present", ignoreCase = true), failure.message)
    }
    }

    @Test
    fun journey_recaptcha_login_error_stops_all_further_calls() { runBlocking {
        val bridge = StubBridge(loginPayload = """{"errors":[{"message":"reCAPTCHA challenge required","extensions":{"code":"RECAPTCHA_CHALLENGE"}}]}""")
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, """{"username":"viewer@example.com","password":"secret"}""").login()
        }
        assertTrue(failure.message!!.contains("reCAPTCHA"), failure.message)
        assertTrue(failure.message!!.contains("cannot complete"), failure.message)
        // The login mutation is the last call: no token exchange, DSS,
        // profile, content or media call may follow a challenge.
        assertTrue(bridge.bodies.any { "mutation login" in it }, bridge.bodies.toString())
        assertTrue(bridge.urls.none { "token.example" in it || "orch.example" in it || "explore.example" in it || "media.example" in it }, bridge.urls.toString())
        assertEquals(bridge.bodies.indexOfLast { "mutation login" in it }, bridge.bodies.lastIndex, bridge.bodies.toString())
        assertEquals(4, bridge.urls.size, bridge.urls.toString())
    }
    }

    @Test
    fun journey_pending_oidc_completion_stores_no_token_and_stops() { runBlocking {
        val bridge = StubBridge(loginPayload = """{"data":{"login":{"user":{"keys":{"identityId":"i1"}},"pendingOIDCCompletion":{"interactionToken":"tok-1","pending":true}}}}""")
        val saved = mutableListOf<Map<String, String>>()
        val failure = assertFailsWith<IllegalStateException> {
            provider(bridge, """{"username":"viewer@example.com","password":"secret"}""", onSaveConfig = { saved += it }).login()
        }
        assertTrue(failure.message!!.contains("cannot complete"), failure.message)
        assertTrue(saved.isEmpty(), saved.toString())
        assertTrue(bridge.urls.none { "token.example" in it || "orch.example" in it || "media.example" in it }, bridge.urls.toString())
        assertEquals(bridge.bodies.indexOfLast { "mutation login" in it }, bridge.bodies.lastIndex, bridge.bodies.toString())
    }
    }

    @Test
    fun journey_region_from_token_exchange_carries_and_refresh_region_is_adopted() { runBlocking {
        // Token exchange returns x-bamtech-region: every later edge
        // call in the same login (DSS, profile) carries it back.
        val loginBridge = StubBridge(tokenRegion = true)
        val session = provider(loginBridge, """{"username":"viewer@example.com","password":"secret"}""").login()
        assertEquals("GB", session["region"])
        val tokenIndex = loginBridge.urls.indexOfFirst { "token.example" in it }
        assertTrue(tokenIndex >= 0, loginBridge.urls.toString())
        val laterHeaders = loginBridge.headersSeen.drop(tokenIndex + 1)
        assertTrue(laterHeaders.isNotEmpty() && laterHeaders.all { it["x-bamtech-region"] == "GB" }, laterHeaders.toString())
        // A refresh that answers with a new region adopts it: the
        // saved session and subsequent content/media calls use it.
        val refreshBridge = StubBridge(refreshRegion = "FR")
        val saved = mutableListOf<Map<String, String>>()
        val cfg = configJsonOf(session + mapOf("expiresAt" to "1", "refreshToken" to "dss-refresh"))
        provider(refreshBridge, cfg, onSaveConfig = { saved += it }).resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertTrue(saved.any { it["region"] == "FR" }, saved.toString())
        val refreshIndex = refreshBridge.bodies.indexOfFirst { "\"operationName\":\"refreshToken\"" in it }
        assertTrue(refreshIndex >= 0, refreshBridge.bodies.toString())
        val afterRefresh = refreshBridge.headersSeen.drop(refreshIndex + 1)
        assertTrue(afterRefresh.isNotEmpty() && afterRefresh.all { it["x-bamtech-region"] == "FR" }, afterRefresh.toString())
    }
    }

    @Test
    fun journey_two_titles_share_one_bootstrap_fetch() { runBlocking {
        // First title with a valid token but no cached bootstrap:
        // the resolve fetches it once and persists configJson via
        // the session save, so the second title reuses the parse.
        val bridge = StubBridge()
        val saved = mutableListOf<Map<String, String>>()
        val base = mapOf("accessToken" to "dss-tok", "expiresAt" to "9999999999999")
        val movie = provider(bridge, configJsonOf(base), onSaveConfig = { saved += it })
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/disney.mpd", movie.streamUrl)
        val merged = saved.fold(base) { acc, s -> acc + s }
        assertTrue(merged["configJson"]?.contains("services") == true, saved.toString())
        val episode = provider(bridge, configJsonOf(merged), onSaveConfig = { saved += it })
            .resolve(tmdbId = 43, mediaType = MediaType.TV, season = 2, episode = 2)
        assertEquals("Second", episode.title)
        assertEquals(1, bridge.urls.count { "client-sdk-configs" in it }, bridge.urls.toString())
    }
    }

    @Test
    fun switch_profile_mutation_uses_its_include_variables() { runBlocking {
        // Live, a switchProfile whose declared $include* variables are
        // never used is rejected (400 variable-not-used, probed
        // anonymously); the shipped document must use all three.
        val bridge = StubBridge()
        val session = provider(bridge, """{"username":"viewer@example.com","password":"secret"}""").login()
        assertEquals("prof-1", session["profileId"])
        assertTrue(
            bridge.bodies.any {
                "switchProfile" in it && "@include(if: \$includeIdentity)" in it &&
                    "@include(if: \$includeAccountConsentToken)" in it && "@include(if: \$includeSubscriber)" in it
            },
            bridge.bodies.toString(),
        )
        // Every edge call carries the bootstrap common edge-accept header.
        assertTrue(
            bridge.headersSeen.any { it["X-DSS-Edge-Accept"] == "vnd.dss.edge+json; version=2" },
            bridge.headersSeen.toString(),
        )
    }
    }

    @Test
    fun first_run_account_creates_first_profile() { runBlocking {
        // me returns no profiles at all: the plugin creates the first
        // profile (minimal CreateProfileInput, probed shape-valid
        // anonymously) and adopts the one the server activates.
        val bridge = StubBridge(noProfiles = true)
        val session = provider(bridge, """{"username":"viewer@example.com","password":"secret"}""").login()
        assertEquals("prof-new", session["profileId"])
        assertTrue(
            bridge.bodies.any { "createProfile" in it && "\"profileName\":\"Profile 1\"" in it },
            bridge.bodies.toString(),
        )
        assertTrue(bridge.bodies.none { "switchProfile" in it }, bridge.bodies.toString())
    }
    }

    @Test
    fun first_run_account_switches_when_create_does_not_activate() { runBlocking {
        // Creation that returns profiles but no activeProfile falls
        // back to switching to the created profile; only the
        // server-confirmed active id is stored (the stub confirms
        // prof-1 for any switch, as in the existing profile tests).
        val bridge = StubBridge(noProfiles = true, createDoesNotActivate = true)
        val session = provider(bridge, """{"username":"viewer@example.com","password":"secret"}""").login()
        assertTrue(
            bridge.bodies.any { "switchProfile" in it && "\"profileId\":\"prof-new\"" in it },
            bridge.bodies.toString(),
        )
        assertEquals("prof-1", session["profileId"])
    }
    }

    @Test
    fun site_search_prefers_kind_matching_hit() { runBlocking {
        val bridge = StubBridge(exploreMiss = true, mixedSiteHits = true)
        val source = provider(bridge, """{"accessToken":"dss-tok","expiresAt":9999999999999}""")
            .resolve(tmdbId = 45, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/disney.mpd", source.streamUrl)
        assertTrue(bridge.bodies.any { "\"playbackId\":\"cid-movie\"" in it }, bridge.bodies.toString())
    }
    }

    @Test
    fun probe_reports_not_ok_on_anonymous_stand_in_hit() { runBlocking {
        // Explore misses and site search can only stand in an
        // untitled first hit: that is not a working signed-in search
        // and the probe must not report ok for it.
        val bridge = StubBridge(exploreMiss = true)
        val config = """{"accessToken":"dss-tok","expiresAt":"9999999999999","profileId":"prof-1"}"""
        val result = provider(bridge, config).probe()
        assertTrue(!result.ok, result.detail)
        assertTrue(result.detail.contains("stand-in"), result.detail)
    }
    }

    @Test
    fun probe_persists_freshly_fetched_bootstrap_via_session() { runBlocking {
        // No stored configJson: probe fetches the ~100 KB bootstrap,
        // and must return it in the session field (bootstrap marks
        // the call dirty) or the host persists nothing.
        val bridge = StubBridge()
        val saved = mutableListOf<Map<String, String>>()
        val config = """{"accessToken":"dss-tok","expiresAt":"9999999999999","profileId":"prof-1"}"""
        val result = provider(bridge, config, onSaveConfig = { saved += it }).probe()
        assertTrue(result.ok, result.detail)
        assertTrue(saved.any { it["configJson"]?.contains("services") == true }, saved.toString())
    }
    }

    @Test
    fun probe_with_stored_session_searches_only() { runBlocking {
        val bridge = StubBridge()
        val config = """{"accessToken":"dss-tok","expiresAt":"9999999999999","profileId":"prof-1"}"""
        val result = provider(bridge, config).probe()
        assertTrue(result.ok, result.detail)
        assertEquals("search", result.stage)
        assertTrue(bridge.urls.none { "media.example" in it }, bridge.urls.toString())
    }
    }

}
