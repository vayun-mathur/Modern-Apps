package com.vayunmathur.madeveloper.data

import com.vayunmathur.library.log.Log
import java.io.File
import java.io.IOException

/** One persisted last-good payload: raw JSON plus when it was fetched. */
data class LastGoodEntry(
    val text: String,
    val fetchedAtMillis: Long,
)

/**
 * Disk persistence for last-good host JSON, so a backend outage renders the
 * previous data (marked stale) instead of blanking the app.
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
    )
}

/**
 * [LastGoodStore] over plain files in [dir]: `<key>.json` for the payload and
 * `<key>.meta` for the fetch time. Writing via a temp file + rename keeps a
 * crash mid-write from leaving a truncated payload behind.
 */
class FileLastGoodStore(
    private val dir: File,
) : LastGoodStore {
    override fun read(key: String): LastGoodEntry? {
        if (!SAFE_KEY.matches(key)) return null
        return try {
            val json = File(dir, "$key.json")
            if (!json.isFile) return null
            val meta = File(dir, "$key.meta")
            if (!meta.isFile) return null
            val at = meta.readText().trim().toLongOrNull() ?: return null
            LastGoodEntry(json.readText(), at)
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
    ) {
        if (!SAFE_KEY.matches(key)) return
        val tmp = File(dir, "$key.json.tmp")
        val metaTmp = File(dir, "$key.meta.tmp")
        try {
            dir.mkdirs()
            val target = File(dir, "$key.json")
            tmp.writeText(text)
            if (tmp.renameTo(target)) {
                val metaTarget = File(dir, "$key.meta")
                metaTmp.writeText(fetchedAtMillis.toString())
                if (!metaTmp.renameTo(metaTarget)) {
                    metaTarget.writeText(fetchedAtMillis.toString())
                    metaTmp.delete()
                }
            } else {
                tmp.delete()
            }
        } catch (e: IOException) {
            tmp.delete()
            metaTmp.delete()
            logStatus("Failed to persist cached '$key'", e)
        } catch (e: SecurityException) {
            logStatus("Permission denied persisting cached '$key'", e)
        }
    }

    private fun logStatus(
        message: String,
        tr: Throwable,
    ) {
        runCatching { Log.status(TAG, message, tr) }
    }

    private companion object {
        const val TAG = "FileLastGoodStore"
        val SAFE_KEY = Regex("^[a-zA-Z0-9_-]+$")
    }
}
