package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.JS_PLUGIN_MAX_CHARS
import com.vayunmathur.uniflix.domain.JsPluginManifest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * File-level hygiene for the four maintained plugins: each shipped file
 * parses under the real QuickJS engine (its `servers()` call succeeds with
 * no network), declares the expected identity, and stays within
 * [JS_PLUGIN_MAX_CHARS] with headroom. Only Netflix asserted `servers()`
 * on the real file before; this covers all four.
 */
class PluginFileHygieneTest {

    private val stubBridge = object : NetworkBridge {
        override suspend fun fetch(
            url: String,
            method: String,
            headers: Map<String, String>,
            body: ByteArray?,
        ): FetchResult = FetchResult(status = 200, bytes = "{}".toByteArray())
    }

    private fun pluginFile(name: String): File {
        val candidates = listOf(File("plugins/$name"), File("uniflix/plugins/$name"))
        return candidates.firstOrNull { it.isFile }
            ?: error("$name not found from ${File(".").absolutePath}")
    }

    @Test
    fun all_four_plugins_parse_and_answer_servers_under_real_engine() { runBlocking {
        val expected = linkedMapOf(
            "disneyplus.js" to ("com.vayunmathur.uniflix.disneyplus" to listOf("Disney+")),
            "max.js" to ("com.vayunmathur.uniflix.max" to listOf("Max")),
            "netflix.js" to ("com.vayunmathur.uniflix.netflix" to listOf("Netflix")),
            "paramountplus.js" to ("com.vayunmathur.uniflix.paramountplus" to listOf("Paramount+")),
        )
        for ((fileName, idAndServers) in expected) {
            val (expectedId, expectedServers) = idAndServers
            val source = pluginFile(fileName).readText()
            assertTrue(
                source.length < JS_PLUGIN_MAX_CHARS,
                "$fileName is ${source.length} chars, max is $JS_PLUGIN_MAX_CHARS",
            )
            val manifest = JsPluginManifest.parse(source)
            assertEquals(expectedId, manifest.id, fileName)
            assertTrue(manifest.version.isNotBlank(), "$fileName declares no version")
            val engine = JsPluginEngine(manifest, stubBridge)
            val expectedJson = expectedServers.joinToString(prefix = "[\"", postfix = "\"]", separator = "\",\"")
            assertEquals(expectedJson, engine.servers(), fileName)
        }
    } }

    @Test
    fun plugin_readme_versions_match_shipped_headers() {
        val readme = pluginFile("README.md").readText()
        for (fileName in listOf("disneyplus.js", "max.js", "netflix.js", "paramountplus.js")) {
            val headerVersion = JsPluginManifest.parse(pluginFile(fileName).readText()).version
            val readmeVersion = Regex("""`$fileName` \(version ([^,\)]+)""").find(readme)?.groupValues?.get(1)
            assertEquals(headerVersion, readmeVersion, "$fileName README version vs shipped header")
        }
    }
}
