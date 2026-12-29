package com.vayunmathur.uniflix.domain

/** Maximum accepted plugin file size (512 KiB of JS source). */
const val JS_PLUGIN_MAX_CHARS = 512 * 1024

private const val HEADER_PREFIX = "@uniflix-plugin"
private val ID_PATTERN = Regex("[a-z0-9][a-z0-9._-]*")

/**
 * Identity + source of an installable JavaScript plugin.
 *
 * The file declares itself in a leading comment header:
 * `// @uniflix-plugin id=<id> name=<name> version=<version>`
 * followed by the plugin JS.
 *
 * The host ([data.JsPluginEngine]) exposes capabilities only; all provider
 * logic lives in [jsSource]. Pure (no Android) so parsing is unit-testable.
 */
data class JsPluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val jsSource: String,
) {
    /** Shared constants and helpers for JsPluginManifest. */
    companion object {
        /** Parses and validates a plugin file; throws [ManifestError.Parse] when invalid. */
        fun parse(source: String): JsPluginManifest {
            if (source.length > JS_PLUGIN_MAX_CHARS) {
                throw ManifestError.Parse(
                    "Plugin file too large (${source.length} chars, max $JS_PLUGIN_MAX_CHARS)",
                )
            }
            val lines = source.lines()
            val header = lines.firstOrNull { HEADER_PREFIX in it }
                ?: throw ManifestError.Parse(
                    "Not a UniFlix plugin: missing '$HEADER_PREFIX id=.. name=.. version=..' header",
                )
            val id = field(header, "id") ?: throw ManifestError.Parse("Plugin header missing id=")
            val name = field(header, "name") ?: throw ManifestError.Parse("Plugin header missing name=")
            val version = field(header, "version")
                ?: throw ManifestError.Parse("Plugin header missing version=")
            if (!ID_PATTERN.matches(id)) {
                throw ManifestError.Parse("Plugin id must match [a-z0-9._-]: '$id'")
            }
            if (name.isBlank()) throw ManifestError.Parse("Plugin name must not be blank")
            if (version.isBlank()) throw ManifestError.Parse("Plugin version must not be blank")

            return JsPluginManifest(
                id = id,
                name = name,
                version = version,
                jsSource = source,
            )
        }

        private fun field(header: String, key: String): String? {
            // Word-boundary anchor: a key must not match the tail of another
            // field name (e.g. `id=` inside `android=`).
            val pattern = Regex("(?:^|\\s)$key=(\"[^\"]*\"|\\S+)")
            val raw = pattern.find(header)?.groupValues?.getOrNull(1) ?: return null
            return raw.removeSurrounding("\"")
        }
    }
}
