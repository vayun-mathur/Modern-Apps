package com.vayunmathur.backup.data.backend

import android.net.Uri
import android.util.Base64
import androidx.core.net.toUri
import com.vayunmathur.library.network.NetworkClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * [BackupBackend] over a WebDAV/Nextcloud remote, using the platform HTTP stack
 * ([NetworkClient], HttpURLConnection / OkHttp — including WebDAV verbs
 * MKCOL/PROPFIND). Blobs are files under [baseUrl]; directories are WebDAV
 * collections. Authentication is HTTP Basic.
 *
 * Reads stream directly off the HTTP response so large blobs (> 64 MiB) do not
 * hit buffered body limits. PUT still buffers the blob (known Content-Length),
 * so very large full-data app blobs are best sent to a [SafBackend].
 */
class WebDavBackend(
    baseUrl: String,
    username: String,
    password: String,
    displayName: String? = null,
) : BackupBackend {

    private val base = baseUrl.trimEnd('/')
    private val authHeader: String? =
        if (username.isEmpty() && password.isEmpty()) {
            null
        } else {
            "Basic " + Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        }

    override val displayName: String = displayName ?: (base.toUri().host ?: "WebDAV")

    private fun pathSegments(path: String): List<String> =
        path.split('/').filter { it.isNotEmpty() }.onEach { seg ->
            if (seg == "." || seg == "..") throw IOException("invalid path segment: $seg")
        }

    private fun url(segments: List<String>): String {
        val encoded = segments.joinToString("/") { Uri.encode(it) }
        return if (encoded.isEmpty()) base else "$base/$encoded"
    }

    private fun url(path: String): String = url(pathSegments(path))

    private fun headers(vararg extra: Pair<String, String>): Map<String, String> = buildMap {
        authHeader?.let { put("Authorization", it) }
        for ((k, v) in extra) put(k, v)
    }

    override suspend fun ensureDir(path: String) {
        ensureDirSegments(pathSegments(path))
    }

    private suspend fun ensureDirSegments(segments: List<String>) {
        // MKCOL creates a single collection; create each ancestor progressively.
        val prefix = mutableListOf<String>()
        for (seg in segments) {
            prefix.add(seg)
            val resp = NetworkClient.execute(
                url(prefix),
                method = "MKCOL",
                headers = headers(),
                useSystemTrust = true,
            )
            // 201 created; 405/301/200 tolerated as "already exists"; 409 is a
            // parent race and also tolerated. Anything else (401/403/500...) is
            // a real failure and must not be silently treated as success.
            if (resp.status !in intArrayOf(HTTP_CREATED, HTTP_METHOD_NOT_ALLOWED, HTTP_MOVED, HTTP_OK, HTTP_CONFLICT)) {
                throw IOException("WebDAV MKCOL ${prefix.joinToString("/")} failed: ${resp.status}")
            }
        }
    }

    override suspend fun write(path: String, writer: suspend (OutputStream) -> Unit) =
        withContext(Dispatchers.IO) {
            val segments = pathSegments(path)
            if (segments.isEmpty()) throw IOException("cannot write to empty path")
            val buffer = ByteArrayOutputStream()
            writer(buffer)
            if (segments.size > 1) ensureDirSegments(segments.dropLast(1))
            val resp = NetworkClient.execute(
                url(segments),
                method = "PUT",
                headers = headers("Content-Type" to "application/octet-stream"),
                body = buffer.toByteArray(),
                useSystemTrust = true,
            )
            if (!resp.isSuccess) throw IOException("WebDAV PUT $path failed: ${resp.status}")
        }

    override suspend fun <T> read(path: String, reader: suspend (InputStream) -> T): T =
        withContext(Dispatchers.IO) {
            val segments = pathSegments(path)
            if (segments.isEmpty()) throw FileNotFoundException(path)
            val (status, _, stream) = NetworkClient.performRequestInputStream(
                url(segments),
                method = "GET",
                headers = headers(),
                useSystemTrust = true,
            )
            stream.use { input ->
                checkGetStatus(status, path)
                reader(input)
            }
        }

    private fun checkGetStatus(status: Int, path: String) {
        if (status == HTTP_NOT_FOUND) throw FileNotFoundException(path)
        if (status !in HTTP_OK..HTTP_SUCCESS_MAX) {
            throw IOException("WebDAV GET $path failed: $status")
        }
    }

    override suspend fun list(dir: String): List<String> = withContext(Dispatchers.IO) {
        val targetUrl = url(dir)
        val resp = NetworkClient.execute(
            targetUrl,
            method = "PROPFIND",
            headers = headers("Depth" to "1", "Content-Type" to "application/xml"),
            body = PROPFIND_BODY,
            useSystemTrust = true,
        )
        if (resp.status == HTTP_NOT_FOUND) return@withContext emptyList()
        if (!resp.isSuccess && resp.status != HTTP_MULTI_STATUS) {
            throw IOException("WebDAV PROPFIND $dir failed: ${resp.status}")
        }
        val selfPath = targetUrl.toUri().path?.trimEnd('/') ?: ""
        val childPrefix = "$selfPath/"
        HREF_REGEX.findAll(resp.text)
            .mapNotNull { normalizeHrefPath(it.groupValues[1]) }
            .filter { it.startsWith(childPrefix) }
            .map { it.removePrefix(childPrefix) }
            .filter { it.isNotEmpty() && '/' !in it }
            .distinct()
            .toList()
    }

    override suspend fun delete(path: String) {
        val segments = pathSegments(path)
        if (segments.isEmpty()) return
        val resp = NetworkClient.execute(
            url(segments),
            method = "DELETE",
            headers = headers(),
            useSystemTrust = true,
        )
        if (!resp.isSuccess && resp.status != HTTP_NOT_FOUND) {
            throw IOException("WebDAV DELETE $path failed: ${resp.status}")
        }
    }

    override suspend fun exists(path: String): Boolean {
        val resp = NetworkClient.execute(
            url(path),
            method = "PROPFIND",
            headers = headers("Depth" to "0"),
            useSystemTrust = true,
        )
        return when {
            resp.status == HTTP_MULTI_STATUS || resp.isSuccess -> true
            resp.status == HTTP_NOT_FOUND -> false
            else -> throw IOException("WebDAV PROPFIND $path failed: ${resp.status}")
        }
    }

    private fun normalizeHrefPath(rawHref: String): String? {
        val trimmed = unescapeXml(rawHref.trim())
        if (trimmed.isEmpty()) return null
        // RFC 4918 permits absolute URLs as well as origin-relative paths in
        // <d:href>; extracting the decoded path normalizes both against selfPath.
        val path = trimmed.toUri().path ?: Uri.decode(trimmed)
        return path.trimEnd('/')
    }

    private fun unescapeXml(value: String): String =
        XML_NUMERIC_ENTITY.replace(value) { match ->
            val hex = match.groupValues[1]
            val dec = match.groupValues[2]
            val codePoint = if (hex.isNotEmpty()) hex.toIntOrNull(HEX_RADIX) else dec.toIntOrNull()
            if (codePoint != null && Character.isValidCodePoint(codePoint)) {
                String(Character.toChars(codePoint))
            } else {
                match.value
            }
        }
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")

    /** HTTP status constants used by [WebDavBackend]. */
    companion object {
        private const val HTTP_OK = 200
        private const val HTTP_CREATED = 201
        private const val HTTP_SUCCESS_MAX = 299
        private const val HTTP_MOVED = 301
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_CONFLICT = 409
        private const val HTTP_METHOD_NOT_ALLOWED = 405
        private const val HTTP_MULTI_STATUS = 207
        private const val HEX_RADIX = 16

        private const val PROPFIND_BODY =
            """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
        private val HREF_REGEX = Regex(
            "<(?:[a-zA-Z0-9_-]+:)?href(?:\\s[^>]*)?>([^<]+)</(?:[a-zA-Z0-9_-]+:)?href\\s*>",
            RegexOption.IGNORE_CASE,
        )
        private val XML_NUMERIC_ENTITY = Regex("&#(?:x([0-9a-fA-F]+)|([0-9]+));")
    }
}
