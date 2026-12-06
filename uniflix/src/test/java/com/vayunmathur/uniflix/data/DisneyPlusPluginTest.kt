package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.MediaType
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/** The shipped Disney+ plugin file, driven through the real JS engine with a stubbed network. */
class DisneyPlusPluginTest {

    private fun pluginSource(): String {
        val candidates = listOf(File("plugins/disneyplus.js"), File("uniflix/plugins/disneyplus.js"))
        val file = candidates.firstOrNull { it.isFile }
            ?: error("disneyplus.js not found from ${File(".").absolutePath}")
        return file.readText()
    }

    private fun bridge() = object : NetworkBridge {
        override suspend fun fetch(
            url: String,
            method: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): FetchResult {
            val payload = when {
                "client-sdk-configs" in url ->
                    """{"commonValues":{},"services":{"orchestration":{"endpoints":{"federatedGraph":{"href":"https://orch.example/graphql"}}},"explore":{"endpoints":{"search":{"href":"https://explore.example/search"}}},"media":{"endpoints":{"mediaPayload":{"href":"https://media.example/payload"}}},"drm":{"endpoints":{"widevineLicense":{"href":"https://lic.example/wv"}}}}}"""
                "registerIdentityDevice" in (body?.decodeToString() ?: "") ->
                    """{"data":{"registerIdentityDevice":{"identityDevice":{"deviceId":"dev-1"},"grant":{"grantType":"device","assertion":"assert-1"}}}}"""
                "exchangeDeviceGrantForAccessToken" in (body?.decodeToString() ?: "") ->
                    """{"extensions":{"sdk":{"token":{"accessToken":"dss-tok","refreshToken":"dss-refresh","expiresIn":3600}}}}"""
                "registerDevice" in (body?.decodeToString() ?: "") ->
                    """{"data":{"registerDevice":{"grant":{"assertion":"dss-assert"}}}}"""
                "getSiteConfig" in (body?.decodeToString() ?: "") ->
                    """{"data":{"getSiteConfig":{"security":{"reCAPTCHA":{"enabled":false}}}}}"""
                "mutation login" in (body?.decodeToString() ?: "") ->
                    """{"data":{"login":{"tokens":{"idToken":"id-tok"},"oneIDToken":{"access_token":"one-tok","refresh_token":"one-refresh","ttl":3600}}}}"""
                "explore.example" in url ->
                    """{"containers":[{"items":[{"id":"mv-1","title":"Space Movie","type":"movie"}]}]}"""
                "media.example" in url ->
                    """{"stream":{"sources":[{"complete":{"url":"https://cdn.example/disney.mpd"}}]}}"""
                else -> return FetchResult(status = 404, bytes = ByteArray(0))
            }
            return FetchResult(status = 200, bytes = payload.toByteArray())
        }
    }

    private fun provider(config: String) = JsStreamProvider(
        manifest = JsPluginManifest.parse(pluginSource()),
        displayName = "Disney+",
        configJson = config,
        network = bridge(),
        titleFor = { _, _ -> "Space Movie" to 2024 },
    )

    @Test
    fun login_returns_dss_access_token() { runBlocking {
        val session = provider("""{"username":"viewer@example.com","password":"secret"}""").login()
        assertEquals("dss-tok", session["accessToken"])
        assertEquals("dev-1", session["deviceId"])
    }
    }

    @Test
    fun resolves_movie_to_dash_and_widevine() { runBlocking {
        val source = provider("""{"accessToken":"dss-tok","expiresAt":9999999999999}""")
            .resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/disney.mpd", source.streamUrl)
        assertEquals("https://lic.example/wv", source.drm?.licenseUrl)
        assertEquals("Bearer dss-tok", source.drm?.headers?.get("Authorization"))
    }
    }
}
