package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.MediaType
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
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
        override suspend fun fetch(
            url: String,
            method: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): FetchResult {
            val payload = when {
                "feature-flags/decisions" in url ->
                    """{"config-hmac":{"config":{"id":"key-1","key":"c2VjcmV0"}}}"""
                "/login" in url && "v2_token" !in url -> {
                    loginHeaders += headers
                    """{"data":{"attributes":{"realm":null,"token":"gi-tok"}}}"""
                }
                "v2_token" in url ->
                    """{"data":{"attributes":{"token":"access-tok"}},"included":[{"attributes":{"token":"refresh-tok"}}]}"""
                "search/result" in url ->
                    """{"target":{"items":[{"id":"vid-1","name":"Space Show","videoType":"movie"}]}}"""
                "playbackInfo" in url ->
                    """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":true,"schemes":{"widevine":{"licenseUrl":"https://lic.example/wv"}}}}"""
                else -> return FetchResult(status = 404, bytes = ByteArray(0))
            }
            return FetchResult(status = 200, bytes = payload.toByteArray())
        }
    }

    private fun provider(config: String, network: NetworkBridge) = JsStreamProvider(
        manifest = JsPluginManifest.parse(pluginSource()),
        displayName = "Max",
        configJson = config,
        network = network,
        titleFor = { _, _ -> "Space Show" to 2024 },
    )

    @Test
    fun login_signs_and_exchanges_tokens() { runBlocking {
        val b = bridge()
        val session = provider("""{"username":"viewer@example.com","password":"secret"}""", b).login()
        assertEquals("access-tok", session["accessToken"])
        assertEquals("refresh-tok", session["refreshToken"])
        // Bolt signing header shape: <keyId>:<tsSeconds>:<hex, no leading zeros>.
        val sig = b.loginHeaders.single()["x-disco-client-id"]!!
        val parts = sig.split(":")
        assertEquals("key-1", parts[0])
        assertTrue(parts[1].all { it.isDigit() } && parts[1].length >= 9, sig)
        assertTrue(parts[2].isNotEmpty() && parts[2].all { it in '0'..'9' || it in 'a'..'f' }, sig)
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
}
