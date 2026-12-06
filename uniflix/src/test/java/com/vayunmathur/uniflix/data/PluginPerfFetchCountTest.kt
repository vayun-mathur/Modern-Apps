package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.domain.PluginRegistry
import com.vayunmathur.uniflix.domain.ResolutionResult
import com.vayunmathur.uniflix.domain.StreamProvider
import com.vayunmathur.uniflix.domain.VideoSource
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

/**
 * Fetch-count (not wall-clock) performance tests for the plugin system.
 *
 * Each stub honours the page-size parameter in its URL the way the real
 * service does (items are sliced by begin/rows or page[number]/page[size]),
 * so a count here is the number of sequential __ufetch round trips a
 * resolve() would make. At ~300 ms per real fetch, 100 sequential fetches
 * exhaust the engine's 30 s wall; counts are asserted exactly so a paging
 * regression fails deterministically instead of flaking on timing.
 * Timing checks, where present, use very loose bounds only.
 */
class PluginPerfFetchCountTest {

    private fun source(file: String): String {
        val candidates = listOf(File("plugins/$file"), File("uniflix/plugins/$file"))
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("$file not found from ${File(".").absolutePath}")
    }

    private fun queryParam(url: String, name: String): String? =
        url.substringAfter('?', "").split('&').firstNotNullOfOrNull {
            val parts = it.split('=', limit = 2)
            if (parts.size == 2 && parts[0] == name) parts[1] else null
        }

    // --- Paramount+: a 180-episode season, target on the last page. ---

    private inner class ParamountLongBridge : NetworkBridge {
        val urls = mutableListOf<String>()
        var sectionFetches = 0
        var ipFetches = 0

        override suspend fun fetch(
            url: String,
            method: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): FetchResult {
            urls += url
            val payload = when {
                "apps/user/ip.json" in url -> {
                    ipFetches++
                    """{"success":true,"ip":"203.0.113.9","region":"US"}"""
                }
                "contentsearch/search.json" in url ->
                    """{"terms":[{"term_type":"show","show_id":42,"title":"Space Show"}]}"""
                "menu.json" in url ->
                    """{"showMenu":[{"links":[{"title":"Episodes","videoConfigUniqueName":"EP"}]}]}"""
                "videos/config/" in url -> """{"sectionIds":[7]}"""
                "videos/section/" in url -> {
                    sectionFetches++
                    val begin = queryParam(url, "begin")?.toIntOrNull() ?: 0
                    val rows = queryParam(url, "rows")?.toIntOrNull() ?: 50
                    val total = 180
                    val items = (begin until minOf(begin + rows, total)).joinToString(",") { i ->
                        """{"contentId":"ep-${i + 1}","seasonNum":"2","episodeNum":"${i + 1}","title":"E${i + 1}"}"""
                    }
                    """{"sectionItems":{"itemCount":$total,"itemList":[$items]}}"""
                }
                "irdeto-control/session-token.json" in url ->
                    """{"success":true,"streamingUrl":"https://cdn.example/s.mpd","url":"https://lic.example/wv","ls_session":"tok"}"""
                else -> return FetchResult(status = 404, bytes = ByteArray(0))
            }
            return FetchResult(status = 200, bytes = payload.toByteArray())
        }
    }

    @Test
    fun paramount_long_show_pages_with_large_rows_and_one_ip_fetch() { runBlocking {
        val bridge = ParamountLongBridge()
        val provider = JsStreamProvider(
            manifest = JsPluginManifest.parse(source("paramountplus.js")),
            displayName = "Paramount+",
            configJson = """{"cookie":"sess=1"}""",
            network = bridge,
            titleFor = { _, _ -> "Space Show" to 2024 },
        )
        val result = provider.resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 175)
        assertEquals("https://cdn.example/s.mpd", result.streamUrl)
        assertEquals("E175", result.title)
        // 180 episodes: rows=100 -> pages at begin 0 and 100 (target in 2nd).
        assertEquals(2, bridge.sectionFetches, bridge.urls.toString())
        assertEquals(1, bridge.ipFetches, bridge.urls.toString())
        // search + menu + config + 2 section pages + ip + topaz.
        assertEquals(7, bridge.urls.size, bridge.urls.toString())
    }
    }

    // --- Max: a 180-episode collection, target on the last page. ---

    private inner class MaxLongBridge : NetworkBridge {
        val urls = mutableListOf<String>()
        var collectionFetches = 0

        override suspend fun fetch(
            url: String,
            method: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): FetchResult {
            urls += url
            val payload = when {
                "session-context/headwaiter" in url ->
                    """{"routing":{"homeMarket":"amer","tenant":"beam"}}"""
                "search/result" in url ->
                    """{"target":{"items":[{"id":"pi-1","show":{"id":"show-1","name":"Space Show","showType":"series"}}]}}"""
                "content/videos" in url -> """{"id":"show-1","videoType":"series"}"""
                "/cms/collections/" in url -> {
                    collectionFetches++
                    val page = queryParam(url, "page[items.number]")?.toIntOrNull() ?: 1
                    val size = queryParam(url, "page[items.size]")?.toIntOrNull() ?: 50
                    val total = 180
                    val totalPages = (total + size - 1) / size
                    val begin = (page - 1) * size
                    val items = (begin until minOf(begin + size, total)).joinToString(",") { i ->
                        """{"id":"ci-${i + 1}","video":{"id":"ep-${i + 1}","name":"E${i + 1}","episodeNumber":${i + 1},"season":{"seasonNumber":2},"edit":{"id":"edit-${i + 1}"}}}"""
                    }
                    """{"items":[$items],"collectionMeta":{"pagination":{"itemsCurrentPage":$page,"itemsTotalPages":$totalPages}}}"""
                }
                "playbackInfo" in url ->
                    """{"manifest":{"url":"https://cdn.example/max.mpd","format":"dash"},"drm":{"drmEnabled":false}}"""
                else -> return FetchResult(status = 404, bytes = ByteArray(0))
            }
            return FetchResult(status = 200, bytes = payload.toByteArray())
        }
    }

    @Test
    fun max_long_show_pages_with_large_page_size() { runBlocking {
        val bridge = MaxLongBridge()
        val provider = JsStreamProvider(
            manifest = JsPluginManifest.parse(source("max.js")),
            displayName = "Max",
            configJson = """{"accessToken":"access-tok"}""",
            network = bridge,
            titleFor = { _, _ -> "Space Show" to 2024 },
        )
        val result = provider.resolve(tmdbId = 42, mediaType = MediaType.TV, season = 2, episode = 175)
        assertEquals("https://cdn.example/max.mpd", result.streamUrl)
        // 180 episodes: size=100 -> 2 collection pages (target in 2nd).
        assertEquals(2, bridge.collectionFetches, bridge.urls.toString())
        // bootstrap + search + videos + 2 collection pages + playback.
        assertEquals(6, bridge.urls.size, bridge.urls.toString())
    }
    }

    // --- Disney+: episodes template is asked for a large first page. ---

    @Test
    fun disney_episodes_request_uses_large_page_size() { runBlocking {
        // Driven through the Disney stub shape from DisneyPlusPluginTest by
        // reusing its bootstrap document; only the episodes URL is checked.
        val bridge = DisneyPerfBridge()
        val provider = JsStreamProvider(
            manifest = JsPluginManifest.parse(source("disneyplus.js")),
            displayName = "Disney+",
            configJson = """{"accessToken":"dss-tok","expiresAt":9999999999999}""",
            network = bridge,
            titleFor = { _, _ -> "Space Show" to 2024 },
        )
        val result = provider.resolve(tmdbId = 43, mediaType = MediaType.TV, season = 2, episode = 2)
        assertEquals("https://cdn.example/disney.mpd", result.streamUrl)
        val episodeUrls = bridge.urls.filter { "/episodes/" in it }
        assertEquals(1, episodeUrls.size, bridge.urls.toString())
        assertTrue(episodeUrls.single().contains("pageSize=100"), episodeUrls.toString())
        // bootstrap is fetched once for the whole resolve.
        assertEquals(1, bridge.urls.count { "client-sdk-configs" in it }, bridge.urls.toString())
    }
    }

    private inner class DisneyPerfBridge : NetworkBridge {
        val urls = mutableListOf<String>()

        override suspend fun fetch(
            url: String,
            method: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): FetchResult {
            urls += url
            val text = body?.decodeToString() ?: ""
            val payload = when {
                "client-sdk-configs" in url ->
                    """{"services":{""" +
                        """"orchestration":{"client":{"endpoints":{"query":{"href":"https://orch.example/public/graphql","method":"POST"}}}},""" +
                        """"explore":{"client":{"endpoints":{"search":{"href":"https://explore.example/{version}/search","method":"GET"}}}},""" +
                        """"content":{"client":{"endpoints":{"getDmcSeasonByNumber":{"href":"https://content.example/season-by-number/{encodedSeriesId}/{seasonNumber}","method":"GET"},"getDmcEpisodes":{"href":"https://content.example/episodes/{seasonId}?pageSize={pageSize}&page={page}","method":"GET"}}}},""" +
                        """"media":{"client":{"endpoints":{"mediaPayload":{"href":"https://media.example/v7/playback/{scenario}","method":"POST"}}},"extras":{"playbackEncryptionDefault":"ctr","mediaQualityDefault":"regular"}},""" +
                        """"drm":{"client":{"endpoints":{"widevineLicense":{"href":"https://lic.example/wv","method":"POST"}}}}}}"""
                "explore.example" in url ->
                    """{"containers":[{"items":[{"id":"sr-1","title":"Space Show","type":"series"}]}]}"""
                "/season-by-number/" in url -> """{"seasonId":"season-2"}"""
                "/episodes/" in url ->
                    """{"items":[{"id":"ep-22","mediaId":"ep-22","title":"Second","seasonNumber":2,"episodeNumber":2}]}"""
                "media.example" in url ->
                    """{"stream":{"sources":[{"complete":{"url":"https://cdn.example/disney.mpd"}}]}}"""
                else -> return FetchResult(status = 404, bytes = ByteArray(0))
            }
            return FetchResult(status = 200, bytes = payload.toByteArray())
        }
    }

    // --- Registry: one slow addon cannot starve every fallback. ---

    private class SlowProvider(
        private val delayMs: Long,
        private val attempts: IntArray,
        private val index: Int,
    ) : StreamProvider() {
        override val name: String = "slow-$index"
        override val supports4k: Boolean = false

        override suspend fun resolve(
            tmdbId: Int,
            mediaType: MediaType,
            season: Int,
            episode: Int,
            server: String?,
        ): VideoSource {
            attempts[index]++
            delay(delayMs)
            throw IllegalStateException("slow-$index failed after delay")
        }
    }

    @Test
    fun registry_resolve_honours_overall_budget() { runBlocking {
        val attempts = IntArray(4)
        val providers = (0 until 4).map { i -> "addon-$i" to SlowProvider(250, attempts, i) }
        val registry = PluginRegistry(providers, resolveBudgetMs = 400)
        val started = System.nanoTime()
        val result = registry.resolve(42, MediaType.MOVIE)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue(result is ResolutionResult.AllFailed, result.toString())
        // Without a budget this would take 4 x 250 ms and try all four.
        assertTrue(elapsedMs < 900, "elapsed ${elapsedMs}ms")
        assertTrue(attempts.sum() < 4, attempts.toList().toString())
        val errors = (result as ResolutionResult.AllFailed).errorsByAddon
        assertTrue(errors.values.any { "budget" in it || "timed out" in it }, errors.toString())
    }
    }

    // --- Engine mechanics: runtime creation + pure-JS SHA-256 cost. ---

    @Test
    fun engine_runtime_creation_and_sha256_100kb_are_not_dominant() { runBlocking {
        // Loose bounds only: this documents that per-call QuickJS creation
        // and pure-JS SHA-256 over a 100 KB body are milliseconds-scale next
        // to a single 300 ms network fetch, without flaking on a loaded CI.
        val plugin = """
            function resolve(a) {
                var data = new Uint8Array(102400);
                for (var i = 0; i < data.length; i++) data[i] = i & 0xff;
                var digest = __usha256(data);
                return JSON.stringify({n: digest.length});
            }
        """.trimIndent()
        val manifest = JsPluginManifest.parse(
            "// @uniflix-plugin id=test.perf name=\"Perf\" version=1.0.0\n$plugin",
        )
        val bridge = object : NetworkBridge {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: ByteArray?,
            ): FetchResult = FetchResult(status = 200, bytes = "{}".toByteArray())
        }
        val started = System.nanoTime()
        repeat(3) {
            val out = JsPluginEngine(manifest, bridge).resolve("{}")
            assertEquals("""{"n":32}""", out)
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue(elapsedMs < 10_000, "3 engine calls took ${elapsedMs}ms")
    }
    }
}
