package com.vayunmathur.web.domain

import java.util.Locale

/**
 * Pure resolver converting HTML `<input type="file" accept="...">` entries into Android
 * document-picker MIME filters `(primaryMimeType, extraMimeTypes)`.
 *
 * Android's `ACTION_OPEN_DOCUMENT` only filters by MIME type — passing raw file extensions
 * like `".pdf"` or `".img"` (or `"application/octet-stream"`) causes DocumentsUI to gray out
 * every file. When any requested token cannot be mapped to a reliable non-generic MIME type,
 * this resolver falls back to the wildcard MIME filter (`WILDCARD to null`) so valid files
 * are never hidden from the user.
 */
object FilePickerAcceptTypes {

    private const val WILDCARD = "*/*"
    private const val OCTET_STREAM = "application/octet-stream"

    private val MIME_TOKEN_REGEX = Regex("^[a-z0-9!#$&^_.+-]+$")

    /**
     * File extensions whose files Android document providers frequently expose as
     * `application/octet-stream` or with inconsistent vendor MIME types. Never narrow the
     * picker for these — doing so grays out the exact files the user wants to pick.
     */
    private val UNRELIABLE_EXTENSIONS = setOf(
        "img",
        "bin",
        "hex",
        "uf2",
        "kdbx",
        "mamaps",
        "apk",
        "iso",
        "raw",
        "elf",
        "fw",
        "rom",
        "sav",
        "dat",
    )

    /**
     * Common web file extensions that Android's `MimeTypeMap` may omit or disagree on across
     * platform versions. Checked before falling back to [extensionLookup].
     */
    private val WELL_KNOWN_EXTENSION_MIMES = mapOf(
        "pdf" to "application/pdf",
        "json" to "application/json",
        "js" to "text/javascript",
        "mjs" to "text/javascript",
        "md" to "text/markdown",
        "markdown" to "text/markdown",
        "svg" to "image/svg+xml",
        "webp" to "image/webp",
        "csv" to "text/csv",
        "xml" to "application/xml",
        "wasm" to "application/wasm",
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "gif" to "image/gif",
        "bmp" to "image/bmp",
        "ico" to "image/x-icon",
        "avif" to "image/avif",
        "heic" to "image/heic",
        "heif" to "image/heif",
        "zip" to "application/zip",
        "txt" to "text/plain",
        "html" to "text/html",
        "htm" to "text/html",
        "css" to "text/css",
        "mp4" to "video/mp4",
        "webm" to "video/webm",
        "mp3" to "audio/mpeg",
        "wav" to "audio/wav",
        "ogg" to "audio/ogg",
        "flac" to "audio/flac",
        "m4a" to "audio/mp4",
    )

    /**
     * Resolves [acceptTypes] from `WebChromeClient.FileChooserParams.acceptTypes` to a pair of:
     * - `first`: value for `Intent.type`
     * - `second`: optional array for `Intent.EXTRA_MIME_TYPES` (`null` when a single MIME type
     *   or wildcard suffices)
     */
    fun resolveFilePickerMimeTypes(
        acceptTypes: Array<String>?,
        extensionLookup: (String) -> String? = { null },
    ): Pair<String, Array<String>?> {
        if (acceptTypes == null || acceptTypes.isEmpty()) return WILDCARD to null

        val tokens = acceptTypes
            .flatMap { it.split(',') }
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }

        if (tokens.isEmpty()) return WILDCARD to null

        val resolved = LinkedHashSet<String>()
        for (token in tokens) {
            if (token == "*" || token == WILDCARD || token == ".*") {
                return WILDCARD to null
            }
            val mime = resolveSingleToken(token, extensionLookup) ?: return WILDCARD to null
            if (mime == WILDCARD || mime == OCTET_STREAM) {
                return WILDCARD to null
            }
            resolved.add(mime)
        }

        if (resolved.isEmpty()) return WILDCARD to null

        // Drop specific subtypes already covered by a wildcard of the same top-level type
        // (e.g. "image/*" subsumes "image/png").
        val wildcardPrefixes = resolved
            .filter { it.endsWith("/*") }
            .map { it.substringBefore('/') + "/" }
            .toSet()

        val collapsed = if (wildcardPrefixes.isEmpty()) {
            resolved.toList()
        } else {
            resolved.filter { mime ->
                mime.endsWith("/*") || wildcardPrefixes.none { prefix -> mime.startsWith(prefix) }
            }
        }

        return when (collapsed.size) {
            0 -> WILDCARD to null
            1 -> collapsed[0] to null
            else -> WILDCARD to collapsed.toTypedArray()
        }
    }

    private fun resolveSingleToken(
        token: String,
        extensionLookup: (String) -> String?,
    ): String? {
        if (token.startsWith('.')) {
            val ext = token.substring(1)
            if (ext.isEmpty() || ext.any { it == '/' || it == '*' || it.isWhitespace() }) return null
            if (ext in UNRELIABLE_EXTENSIONS) return null
            val candidate = WELL_KNOWN_EXTENSION_MIMES[ext]
                ?: extensionLookup(ext)?.trim()?.lowercase(Locale.ROOT)
                ?: return null
            return normalizeAndValidateMime(candidate)
        }
        return normalizeAndValidateMime(token)
    }

    private fun normalizeAndValidateMime(raw: String): String? {
        val base = raw.substringBefore(';').trim().lowercase(Locale.ROOT)
        if (base == WILDCARD) return WILDCARD
        val slash = base.indexOf('/')
        if (slash <= 0 || slash != base.lastIndexOf('/') || slash == base.lastIndex) return null
        val type = base.substring(0, slash)
        val subtype = base.substring(slash + 1)
        if (type == "*") return null
        if (!MIME_TOKEN_REGEX.matches(type)) return null
        if (subtype != "*" && !MIME_TOKEN_REGEX.matches(subtype)) return null
        return "$type/$subtype"
    }
}
