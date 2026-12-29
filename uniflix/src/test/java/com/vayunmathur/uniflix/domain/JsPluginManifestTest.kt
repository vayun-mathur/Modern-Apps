package com.vayunmathur.uniflix.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private fun plugin(
    header: String = "// @uniflix-plugin id=test.plugin name=\"Test Plugin\" version=1.0.0",
    body: String = "function resolve(a){return '{}';}\nfunction servers(){return '[]';}",
): String = buildString {
    appendLine(header)
    append(body)
}

/** Plugin file parsing: header identity and size cap. */
class JsPluginManifestTest {

    @Test
    fun parses_valid_header() {
        val manifest = JsPluginManifest.parse(plugin())
        assertEquals("test.plugin", manifest.id)
        assertEquals("Test Plugin", manifest.name)
        assertEquals("1.0.0", manifest.version)
    }

    @Test
    fun parses_unquoted_header_fields() {
        val manifest = JsPluginManifest.parse(
            plugin(header = "// @uniflix-plugin id=nebula name=Nebula version=2.1"),
        )
        assertEquals("nebula", manifest.id)
        assertEquals("Nebula", manifest.name)
        assertEquals("2.1", manifest.version)
    }

    @Test
    fun rejects_missing_header() {
        assertFailsWith<ManifestError.Parse> {
            JsPluginManifest.parse("function resolve(a){return '{}';}")
        }
    }

    @Test
    fun rejects_missing_id() {
        assertFailsWith<ManifestError.Parse> {
            JsPluginManifest.parse(
                plugin(header = "// @uniflix-plugin name=Nope version=1.0"),
            )
        }
    }

    @Test
    fun rejects_bad_id_characters() {
        assertFailsWith<ManifestError.Parse> {
            JsPluginManifest.parse(
                plugin(header = "// @uniflix-plugin id=BAD_ID! name=Bad version=1.0"),
            )
        }
    }

    @Test
    fun rejects_oversize_file() {
        val big = "// @uniflix-plugin id=big name=Big version=1.0\n" + "x".repeat(JS_PLUGIN_MAX_CHARS)
        assertFailsWith<ManifestError.Parse> { JsPluginManifest.parse(big) }
    }
}
