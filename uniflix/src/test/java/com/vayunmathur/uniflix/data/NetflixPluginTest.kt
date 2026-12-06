package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JsPluginManifest
import com.vayunmathur.uniflix.domain.MediaType
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/** The shipped Netflix plugin file, driven through the real JS engine with a stubbed network. */
class NetflixPluginTest {

    private fun pluginSource(): String {
        val candidates = listOf(File("plugins/netflix.js"), File("uniflix/plugins/netflix.js"))
        val file = candidates.firstOrNull { it.isFile }
            ?: error("netflix.js not found from ${File(".").absolutePath}")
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
                "licensedManifest" in url ->
                    """{"result":{"streamUrl":"https://cdn.example/netflix.mpd","links":{}}}"""
                else -> return FetchResult(status = 404, bytes = ByteArray(0))
            }
            return FetchResult(status = 200, bytes = payload.toByteArray())
        }
    }

    @Test
    fun resolves_with_stored_master_token_to_stream() { runBlocking {
        val provider = JsStreamProvider(
            manifest = JsPluginManifest.parse(pluginSource()),
            displayName = "Netflix",
            configJson = """{"masterToken":"mt-1","esn":"NFANDROID1-PRV-P-L3-ABC"}""",
            network = bridge(),
            titleFor = { _, _ -> "Space Show" to 2024 },
        )
        val source = provider.resolve(tmdbId = 42, mediaType = MediaType.MOVIE)
        assertEquals("https://cdn.example/netflix.mpd", source.streamUrl)
    }
    }
}
