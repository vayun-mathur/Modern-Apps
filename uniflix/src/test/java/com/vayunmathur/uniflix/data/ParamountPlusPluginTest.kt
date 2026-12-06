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
            if ("platform/start.json" in url) {
                return FetchResult(
                    status = 200,
                    bytes = """{"session":{"id":"s1","jwt":"jwt-abc"}}""".toByteArray(),
                )
            }
            if ("identity/v1/login" in url) {
                return FetchResult(
                    status = 200,
                    bytes = """{"result":"ok"}""".toByteArray(),
                    headers = mapOf(
                        "set-cookie" to listOf("sess=abc123; Path=/; HttpOnly", "uid=7; Path=/"),
                    ),
                )
            }
            val payload = when {
                "api.themoviedb.org" in url -> """{"name":"Space Show"}"""
                "vod/search.json" in url -> """
                    {"success":true,"episodes":[
                      {"contentId":"ep-s1e1","seriesTitle":"Space Show","seasonNumber":1,"episodeNumber":1,"videoTitle":"Pilot"},
                      {"contentId":"ep-s2e3","seriesTitle":"Space Show","seasonNumber":2,"episodeNumber":3,"videoTitle":"The Turn"}
                    ]}
                """.trimIndent()
                "streaming-url.json" in url -> """{"streamingUrl":"https://cdn.example/space-show.mpd"}"""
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
            """{"tmdbApiKey":"k","cookie":"sess=1","licenseUrl":"https://lic.example/wv"}""",
        ).resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 3)
        assertEquals("https://cdn.example/space-show.mpd", source.streamUrl)
        assertEquals("The Turn", source.title)
        assertEquals("https://lic.example/wv", source.drm?.licenseUrl)
        assertEquals("widevine", source.drm?.scheme)
        assertEquals("sess=1", source.headers["Cookie"])
    }
    }

    @Test
    fun login_exchanges_credentials_for_a_session_cookie() { runBlocking {
        val session = provider("""{"username":"viewer@example.com","password":"secret"}""").login()
        assertEquals("sess=abc123; uid=7", session["cookie"])
    }
    }

    @Test
    fun resolve_signs_in_automatically_when_only_credentials_are_stored() { runBlocking {
        val source = provider("""{"tmdbApiKey":"k","username":"viewer@example.com","password":"secret"}""")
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
    fun unmatched_episode_reports_the_title_and_episode() { runBlocking {
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"tmdbApiKey":"k"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 9, episode = 9)
        }
        assertTrue(failure.message!!.contains("S9E9"), failure.message)
    }
    }
}
