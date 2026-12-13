package com.vayunmathur.madeveloper.data

import com.vayunmathur.library.log.Log
import java.io.File
import java.io.IOException

/** One persisted last-good payload: raw JSON, fetch time, and optional HTTP validators. */
data class LastGoodEntry(
    val text: String,
    val fetchedAtMillis: Long,
    val etag: String? = null,
    val lastModified: String? = null,
)

/**
 * Disk persistence for last-good host JSON, so a backend outage renders the
 * previous data (marked stale) instead of blanking the app and conditional GETs
 * can revalidate cached entries via `If-None-Match` / `If-Modified-Since`.
 *
 * Keys are short stable names (`repos`, `tests`, …), never URLs, so a host
 * rename does not orphan the cache. Implementations must never throw into
 * the caller: a broken cache is just a cache miss.
 */
interface LastGoodStore {
    fun read(key: String): LastGoodEntry?

    fun write(
        key: String,
        text: String,
        fetchedAtMillis: Long,
        etag: String? = null,
        lastModified: String? = null,
    )

    /**
     * Refreshes metadata for an already-persisted entry without rewriting its
     * JSON payload (used after an HTTP 304 Not Modified revalidation).
     */
    fun updateMeta(
        key: String,
        fetchedAtMillis: Long,
        etag: String? = null,
        lastModified: String? = null,
    ) {
        val existing = read(key) ?: return
        write(
            key = key,
            text = existing.text,
            fetchedAtMillis = fetchedAtMillis,
            etag = etag ?: existing.etag,
            lastModified = lastModified ?: existing.lastModified,
        )
    }
}

/**
 * [LastGoodStore] over plain files in [dir]: `<key>.json` for the payload and
 * `<key>.meta` for the fetch time plus optional `etag=` / `last-modified=`
 * lines (backward-compatible with timestamp-only `.meta` files). Writing via a
 * temp file + rename keeps a crash mid-write from leaving a truncated file.
 */
class FileLastGoodStore(
    private val dir: File,
) : LastGoodStore {
    override fun read(key: String): LastGoodEntry? {
        if (!SAFE_KEY.matches(key)) return null
        return try {
            val json = File(dir, "$key.json")
            if (!json.isFile) return null
            val metaFile = File(dir, "$key.meta")
            if (!metaFile.isFile) return null
            val meta = parseMeta(metaFile.readText()) ?: return null
            LastGoodEntry(
                text = json.readText(),
                fetchedAtMillis = meta.fetchedAtMillis,
                etag = meta.etag,
                lastModified = meta.lastModified,
            )
        } catch (e: IOException) {
            logStatus("Failed to read cached '$key'", e)
            null
        } catch (e: SecurityException) {
            logStatus("Permission denied reading cached '$key'", e)
            null
        }
    }

    override fun write(
        key: String,
        text: String,
        fetchedAtMillis: Long,
        etag: String?,
        lastModified: String?,
    ) {
        if (!SAFE_KEY.matches(key)) return
        val tmp = File(dir, "$key.json.tmp")
        try {
            dir.mkdirs()
            val target = File(dir, "$key.json")
            tmp.writeText(text)
            if (tmp.renameTo(target)) {
                writeMetaFile(key, formatMeta(fetchedAtMillis, etag, lastModified))
            } else {
                tmp.delete()
            }
        } catch (e: IOException) {
            tmp.delete()
            logStatus("Failed to persist cached '$key'", e)
        } catch (e: SecurityException) {
            logStatus("Permission denied persisting cached '$key'", e)
        }
    }

    override fun updateMeta(
        key: String,
        fetchedAtMillis: Long,
        etag: String?,
        lastModified: String?,
    ) {
        if (!SAFE_KEY.matches(key)) return
        try {
            if (!File(dir, "$key.json").isFile) return
            val existingMeta =
                File(dir, "$key.meta")
                    .takeIf { it.isFile }
                    ?.let { parseMeta(it.readText()) }
            val nextEtag = sanitizeHeader(etag) ?: existingMeta?.etag
            val nextLastModified = sanitizeHeader(lastModified) ?: existingMeta?.lastModified
            writeMetaFile(key, formatMeta(fetchedAtMillis, nextEtag, nextLastModified))
        } catch (e: IOException) {
            logStatus("Failed to update cached metadata '$key'", e)
        } catch (e: SecurityException) {
            logStatus("Permission denied updating cached metadata '$key'", e)
        }
    }

    private fun writeMetaFile(
        key: String,
        content: String,
    ) {
        val metaTmp = File(dir, "$key.meta.tmp")
        val metaTarget = File(dir, "$key.meta")
        try {
            metaTmp.writeText(content)
            if (!metaTmp.renameTo(metaTarget)) {
                metaTarget.writeText(content)
                metaTmp.delete()
            }
        } catch (e: IOException) {
            metaTmp.delete()
            throw e
        }
    }

    private fun logStatus(
        message: String,
        tr: Throwable,
    ) {
        runCatching { Log.status(TAG, message, tr) }
    }

    private data class ParsedMeta(
        val fetchedAtMillis: Long,
        val etag: String?,
        val lastModified: String?,
    )

    private companion object {
        const val TAG = "FileLastGoodStore"
        const val ETAG_PREFIX = "etag="
        const val LAST_MODIFIED_PREFIX = "last-modified="
        val SAFE_KEY = Regex("^[a-zA-Z0-9_-]+$")

        fun parseMeta(raw: String): ParsedMeta? {
            val lines =
                raw
                    .lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .toList()
            val at = lines.firstOrNull()?.toLongOrNull() ?: return null
            var etag: String? = null
            var lastModified: String? = null
            for (line in lines.drop(1)) {
                when {
                    line.startsWith(ETAG_PREFIX) ->
                        etag = sanitizeHeader(line.removePrefix(ETAG_PREFIX))
                    line.startsWith(LAST_MODIFIED_PREFIX) ->
                        lastModified = sanitizeHeader(line.removePrefix(LAST_MODIFIED_PREFIX))
                }
            }
            return ParsedMeta(at, etag, lastModified)
        }

        fun formatMeta(
            fetchedAtMillis: Long,
            etag: String?,
            lastModified: String?,
        ): String {
            val cleanEtag = sanitizeHeader(etag)
            val cleanLastModified = sanitizeHeader(lastModified)
            if (cleanEtag == null && cleanLastModified == null) return fetchedAtMillis.toString()
            return buildString {
                append(fetchedAtMillis)
                if (cleanEtag != null) append('\n').append(ETAG_PREFIX).append(cleanEtag)
                if (cleanLastModified != null) append('\n').append(LAST_MODIFIED_PREFIX).append(cleanLastModified)
            }
        }

        fun sanitizeHeader(value: String?): String? {
            val trimmed = value?.trim() ?: return null
            if (trimmed.isEmpty() || trimmed.any { it == '\r' || it == '\n' }) return null
            return trimmed
        }
    }
}
