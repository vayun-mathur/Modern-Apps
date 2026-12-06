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
                    bytes = """{"success":true,"ip":"203.0.113.9"}""".toByteArray(),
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
            val payload = when {
                "api.themoviedb.org" in url -> """{"name":"Space Show"}"""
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
                "videos/section/" in url -> if ("begin=50" in url) """
                    {"sectionItems":{"itemCount":51,"itemList":[
                      {"contentId":"ep-s2e3","seasonNum":"2","episodeNum":"3","title":"The Turn"}
                    ]}}
                """.trimIndent() else """
                    {"sectionItems":{"itemCount":51,"itemList":[
                      {"contentId":"ep-s1e1","seasonNum":"1","episodeNum":"1","title":"Pilot"}
                    ]}}
                """.trimIndent()
                "irdeto-control/session-token.json" in url ->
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
            """{"tmdbApiKey":"k","cookie":"sess=1","licenseUrl":"https://lic.example/wv"}""",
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
    fun unmatched_episode_reports_the_title_and_episode() { runBlocking {
        val failure = assertFailsWith<IllegalStateException> {
            provider("""{"tmdbApiKey":"k"}""")
                .resolve(tmdbId = 42, mediaType = MediaType.TV, season = 9, episode = 9)
        }
        assertTrue(failure.message!!.contains("S9E9"), failure.message)
    }
    }
}
