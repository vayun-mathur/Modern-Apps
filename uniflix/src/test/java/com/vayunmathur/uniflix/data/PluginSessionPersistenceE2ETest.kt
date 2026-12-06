package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.platform.AddonConfigSaver
import java.io.File
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

/**
 * End-to-end session persistence across the host boundary (task area 1):
 * a real shipped plugin's `resolve()` emits a refreshed session, the
 * [AddonConfigSaver] wiring a DetailViewModel construction would use
 * merges it into the stored config, and the *next* provider instance
 * built from that merged config (exactly how RegistryFactory.AllInstalled
 * rebuilds providers per resolve) uses the refreshed credential instead
 * of signing in / refreshing again.
 */
class PluginSessionPersistenceE2ETest {

    private fun pluginFile(name: String): String {
        val candidates = listOf(File("plugins/$name"), File("uniflix/plugins/$name"))
        val file = candidates.firstOrNull { it.isFile }
            ?: error("$name not found from ${File(".").absolutePath}")
        return file.readText()
    }

    /** In-memory stand-in for the encrypted Room config column. */
    private class Store(var config: String) {
        fun saver(scope: kotlinx.coroutines.CoroutineScope) = AddonConfigSaver(
            dbId = 7L,
            loadConfig = { config },
            saveConfig = { merged -> config = merged },
            scope = scope,
        )
    }

    // ---------- Paramount+: cookie refreshed by lazy sign-in in resolve ----------

    private class ParamountBridge : NetworkBridge {
        var loginCalls = 0
        override suspend fun fetch(
            url: String,
            method: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): FetchResult {
            if ("auth/login.json" in url) {
                loginCalls++
                return FetchResult(
                    status = 200,
                    bytes = """{"success":true}""".toByteArray(),
                    headers = mapOf(
                        "set-cookie" to listOf("sess=fresh-cookie; Path=/; HttpOnly", "uid=7; Path=/"),
                    ),
                )
            }
            val payload = when {
                "contentsearch/search.json" in url -> """
                    {"terms":[{"term_type":"show","show_id":42,"title":"Space Show"}]}
                """.trimIndent()
                "menu.json" in url -> """
                    {"showMenu":[{"links":[{"title":"Episodes","videoConfigUniqueName":"SHOW_LANDING_EPISODES"}]}]}
                """.trimIndent()
                "videos/config/" in url -> """{"sectionIds":[7]}"""
                "videos/section/" in url -> """
                    {"sectionItems":{"itemCount":1,"itemList":[
                      {"contentId":"ep-s1e1","seasonNum":"1","episodeNum":"1","title":"Pilot"}
                    ]}}
                """.trimIndent()
                "irdeto-control/session-token.json" in url ->
                    """{"success":true,"streamingUrl":"https://cdn.example/space.mpd","url":"https://lic.example/wv","ls_session":"tok-123"}"""
                else -> return FetchResult(status = 404, bytes = ByteArray(0))
            }
            return FetchResult(status = 200, bytes = payload.toByteArray())
        }
    }

    @Test
    fun paramount_resolveSession_mergesViaSaver_nextProviderUsesFreshCookie() = runTest {
        val bridge = ParamountBridge()
        val store = Store("""{"username":"viewer@example.com","password":"secret"}""")
        val saver = store.saver(this)
        val manifest = JsPluginManifest.parse(pluginFile("paramountplus.js"))

        val first = JsStreamProvider(
            manifest = manifest, displayName = "Paramount+",
            configJson = store.config, network = bridge,
            titleFor = { _, _ -> "Space Show" to 2024 },
            onSaveConfig = saver::save,
        )
        val source1 = first.resolve(tmdbId = 42, mediaType = MediaType.TV, season = 1, episode = 1)
        assertEquals("sess=fresh-cookie; uid=7", source1.headers["Cookie"])
        assertEquals(1, bridge.loginCalls)
        advanceUntilIdle()

        // The saver merged the emitted session into the stored config,
        // keeping the credentials it was stored alongside.
        assertTrue(store.config.contains("\"cookie\":\"sess=fresh-cookie; uid=7\""), store.config)
        assertTrue(store.config.contains("\"username\":\"viewer@example.com\""), store.config)

        // Next provider instance, built from the merged config as
        // RegistryFactory.AllInstalled would build it: no second sign-in,
        // and the stream request carries the refreshed cookie.
        val second = JsStreamProvider(
            manifest = manifest, displayName = "Paramount+",
            configJson = store.config, network = bridge,
            titleFor = { _, _ -> "Space Show" to 2024 },
            onSaveConfig = saver::save,
        )
        val source2 = second.resolve(tmdbId = 42, mediaType = MediaType.TV, season = 1, episode = 1)
        assertEquals(1, bridge.loginCalls)
        assertEquals("sess=fresh-cookie; uid=7", source2.headers["Cookie"])
        advanceUntilIdle()
    }

    // ---------- Max: access token refreshed on an expiring JWT ----------

    private fun jwtWithExp(expSeconds: Long): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        val header = enc.encodeToString("""{"alg":"none"}""".toByteArray())
        val payload = enc.encodeToString("""{"exp":$expSeconds}""".toByteArray())
        return "$header.$payload.sig"
    }

    private class MaxBridge : NetworkBridge {
        var refreshCalls = 0
        val playbackAuth = mutableListOf<String?>()
        override suspend fun fetch(
            url: String,
            method: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): FetchResult {
            val payload = when {
                "refreshToken/exchange" in url -> {
                    refreshCalls++
                    """{"data":{"attributes":{"token":"refreshed-access"}},"included":[{"type":"refreshToken","attributes":{"token":"refreshed-refresh"}}]}"""
                }
                "session-context/headwaiter" in url ->
                    """{"routing":{"homeMarket":"amer","tenant":"beam"}}"""
                "search/result" in url ->
                    """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}"""
                "playbackInfo" in url -> {
                    playbackAuth += headers["Authorization"]
                    """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":true,"schemes":{"widevine":{"licenseUrl":"https://lic.example/wv"}}}}"""
                }
                else -> return FetchResult(status = 404, bytes = ByteArray(0))
            }
            return FetchResult(status = 200, bytes = payload.toByteArray())
        }
    }

    @Test
    fun max_resolveRefresh_mergesViaSaver_nextProviderUsesRefreshedToken() = runTest {
        val bridge = MaxBridge()
        val expiring = jwtWithExp(1L) // fixed, long-expired fixture instant
        val store = Store("""{"accessToken":"$expiring","refreshToken":"old-refresh"}""")
        val saver = store.saver(this)
        val manifest = JsPluginManifest.parse(pluginFile("max.js"))

        val first = JsStreamProvider(
            manifest = manifest, displayName = "Max",
            configJson = store.config, network = bridge,
            titleFor = { _, _ -> "Space Show" to 2024 },
            onSaveConfig = saver::save,
        )
        val source1 = first.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("Bearer refreshed-access", source1.headers["Authorization"])
        assertEquals(1, bridge.refreshCalls)
        advanceUntilIdle()

        assertTrue(store.config.contains("\"accessToken\":\"refreshed-access\""), store.config)
        assertTrue(store.config.contains("\"refreshToken\":\"refreshed-refresh\""), store.config)

        val second = JsStreamProvider(
            manifest = manifest, displayName = "Max",
            configJson = store.config, network = bridge,
            titleFor = { _, _ -> "Space Show" to 2024 },
            onSaveConfig = saver::save,
        )
        val source2 = second.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        // No second refresh exchange: the merged config's token is used as-is.
        assertEquals(1, bridge.refreshCalls)
        assertEquals("Bearer refreshed-access", source2.headers["Authorization"])
        assertEquals("Bearer refreshed-access", bridge.playbackAuth.last())
        advanceUntilIdle()
    }

    // ---------- Disney+: DSS token refreshed on an expired session ----------

    private class DisneyBridge : NetworkBridge {
        var refreshCalls = 0
        val mediaAuth = mutableListOf<String?>()
        override suspend fun fetch(
            url: String,
            method: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): FetchResult {
            val text = body?.decodeToString() ?: ""
            val payload = when {
                "client-sdk-configs" in url ->
                    """{"commonValues":{"platformId":"android"},"services":{""" +
                        """"orchestration":{"client":{"endpoints":{"registerDevice":{"href":"https://orch.example/device/graphql","method":"POST"},"exchangeDeviceGrantForAccessToken":{"href":"https://orch.example/device/graphql","method":"POST"},"refreshToken":{"href":"https://orch.example/device/graphql","method":"POST"}}}},""" +
                        """"token":{"client":{"endpoints":{"exchange":{"href":"https://token.example/token","method":"POST"}}}},""" +
                        """"explore":{"client":{"endpoints":{"search":{"href":"https://explore.example/{version}/search","method":"GET"}}}},""" +
                        """"content":{"client":{"endpoints":{"getSearchResults":{"href":"https://content.example/search/{query}","method":"GET"}}}},""" +
                        """"media":{"client":{"endpoints":{"mediaPayload":{"href":"https://media.example/v7/playback/{scenario}","method":"POST"}}},"extras":{"playbackEncryptionDefault":"ctr","mediaQualityDefault":"regular"}},""" +
                        """"drm":{"client":{"endpoints":{"widevineLicense":{"href":"https://lic.example/wv","method":"POST"}}}}}}"""
                "\"operationName\":\"refreshToken\"" in text -> {
                    refreshCalls++
                    """{"data":{"refreshToken":{"activeSession":{"sessionId":"s-1"}}},"extensions":{"sdk":{"token":{"accessToken":"refreshed-tok","refreshToken":"refreshed-refresh","expiresIn":3600}}}}"""
                }
                "explore.example" in url ->
                    """{"containers":[{"items":[{"id":"mv-1","title":"Space Movie","type":"movie"}]}]}"""
                "media.example" in url -> {
                    mediaAuth += headers["Authorization"]
                    """{"stream":{"sources":[{"complete":{"url":"https://cdn.example/disney.mpd"}}]}}"""
                }
                else -> return FetchResult(status = 404, bytes = ByteArray(0))
            }
            return FetchResult(status = 200, bytes = payload.toByteArray())
        }
    }

    @Test
    fun disney_resolveRefresh_mergesViaSaver_nextProviderUsesRefreshedToken() = runTest {
        val bridge = DisneyBridge()
        val store = Store("""{"accessToken":"old-tok","refreshToken":"dss-refresh","expiresAt":1}""")
        val saver = store.saver(this)
        val manifest = JsPluginManifest.parse(pluginFile("disneyplus.js"))

        val first = JsStreamProvider(
            manifest = manifest, displayName = "Disney+",
            configJson = store.config, network = bridge,
            titleFor = { _, _ -> "Space Movie" to 2024 },
            onSaveConfig = saver::save,
        )
        val source1 = first.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/disney.mpd", source1.streamUrl)
        assertEquals("Bearer refreshed-tok", source1.drm?.headers?.get("Authorization"))
        assertEquals(1, bridge.refreshCalls)
        advanceUntilIdle()

        assertTrue(store.config.contains("\"accessToken\":\"refreshed-tok\""), store.config)
        assertFalse(store.config.contains("old-tok"), store.config)

        val second = JsStreamProvider(
            manifest = manifest, displayName = "Disney+",
            configJson = store.config, network = bridge,
            titleFor = { _, _ -> "Space Movie" to 2024 },
            onSaveConfig = saver::save,
        )
        val source2 = second.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals(1, bridge.refreshCalls)
        assertEquals("Bearer refreshed-tok", source2.drm?.headers?.get("Authorization"))
        advanceUntilIdle()
    }
}
