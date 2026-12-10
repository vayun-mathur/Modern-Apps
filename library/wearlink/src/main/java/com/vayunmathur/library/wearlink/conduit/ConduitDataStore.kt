package com.vayunmathur.library.wearlink.conduit

import com.vayunmathur.library.log.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Persistent latest-wins store behind each conduit host, keyed by
 * (appId, path): the last data item written for a key replaces the
 * previous one, and the whole store is size-capped ([maxItems] entries
 * and [maxTotalBytes] across all bodies, oldest evicted first).
 *
 * Both Watch apps host one over the same [ConduitRouter] data cache,
 * so a snapshot that arrives while the receiving app is not running is
 * still on disk — and replayed from the router cache — when that app
 * next registers, in either direction (phone->watch snapshots and
 * watch->phone state alike). One file per key under [dir]; writes go
 * through a tmp file + rename so a killed write never corrupts a key.
 */
class ConduitDataStore(
    private val dir: File,
    private val maxItems: Int = DEFAULT_MAX_ITEMS,
    private val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    companion object {
        private const val TAG = "ConduitDataStore"
        const val DEFAULT_MAX_ITEMS = 256
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 16L * 1024 * 1024
    }

    private var writeSeq = 0L
    private val writeOrder = mutableMapOf<String, Long>()

    /**
     * Store [body] as the latest item for (appId, path), evicting oldest past
     * the caps while never evicting the item just written. Returns false if
     * rejected or if disk I/O fails.
     */
    @Synchronized
    fun put(
        appId: String,
        path: String,
        body: ByteArray,
    ): Boolean {
        if (appId.isEmpty() || maxItems <= 0 || body.size.toLong() > maxTotalBytes) return false
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory) return false
        val target = fileFor(appId, path)
        val tmp = File(dir, target.name + ".tmp")
        return try {
            FileOutputStream(tmp).use { out ->
                out.write(body)
                out.flush()
                runCatching { out.fd.sync() }
            }
            if (!tmp.renameTo(target)) {
                tmp.delete()
                safeLog("rename failed writing $appId:$path")
                return false
            }
            target.setLastModified(System.currentTimeMillis())
            writeOrder[target.name] = ++writeSeq
            evict(protected = target)
            true
        } catch (e: IOException) {
            runCatching { tmp.delete() }
            safeLog("put failed for $appId:$path: ${e.message}")
            false
        }
    }

    private fun safeLog(message: String) {
        runCatching { Log.status(TAG, message) }
    }

    /** Every stored item, for restoring the router cache at host start. */
    @Synchronized
    fun load(): Map<Pair<String, String>, ByteArray> {
        if (!dir.isDirectory) return emptyMap()
        val result = linkedMapOf<Pair<String, String>, ByteArray>()
        // Oldest first so newer files overwrite older ones if both legacy and
        // escaped filenames ever coexist for the same key.
        val files = itemFiles().sortedWith(compareBy({ writeOrder[it.name] ?: 0L }, { it.lastModified() }))
        for (file in files) {
            val key = keyOf(file) ?: continue
            runCatching { result[key] = file.readBytes() }
        }
        return result
    }

    private fun evict(protected: File) {
        val files =
            itemFiles().sortedWith(
                compareBy<File>(
                    { it.name == protected.name },
                    { writeOrder[it.name] ?: 0L },
                    { it.lastModified() },
                ),
            )
        var totalBytes = files.sumOf { it.length() }
        var count = files.size
        for (file in files) {
            if (count <= maxItems && totalBytes <= maxTotalBytes) break
            if (file.name == protected.name) continue
            totalBytes -= file.length()
            count--
            file.delete()
            writeOrder.remove(file.name)
        }
    }

    private fun itemFiles(): List<File> =
        dir.listFiles()?.filter { it.isFile && it.name.endsWith(".bin") } ?: emptyList()

    private fun fileFor(
        appId: String,
        path: String,
    ): File = File(dir, encode(appId) + "__" + encode(path) + ".bin")

    private fun keyOf(file: File): Pair<String, String>? {
        val parts = file.name.removeSuffix(".bin").split("__", limit = 2)
        if (parts.size != 2) return null
        return decode(parts[0]) to decode(parts[1])
    }

    /**
     * Lossless filesystem-safe UTF-8 percent-encoding: only ASCII `[A-Za-z0-9.-]`
     * pass through verbatim. Underscore (`_`) is encoded as `%5f` so the `__`
     * separator between appId and path is strictly unambiguous, and non-ASCII
     * codepoints encode per UTF-8 byte so they round-trip losslessly.
     */
    private fun encode(value: String): String =
        buildString {
            for (byte in value.encodeToByteArray()) {
                val u = byte.toInt() and 0xFF
                val safe =
                    (u in 'a'.code..'z'.code) ||
                        (u in 'A'.code..'Z'.code) ||
                        (u in '0'.code..'9'.code) ||
                        u == '.'.code ||
                        u == '-'.code
                if (safe) {
                    append(u.toChar())
                } else {
                    append('%')
                    append(HEX_DIGITS[u ushr 4])
                    append(HEX_DIGITS[u and 0x0F])
                }
            }
        }

    private fun decode(value: String): String {
        val out = ByteArrayOutputStream(value.length)
        var i = 0
        while (i < value.length) {
            if (value[i] == '%' && i + 2 <= value.lastIndex) {
                val hi = hexDigitValue(value[i + 1])
                val lo = hexDigitValue(value[i + 2])
                if (hi >= 0 && lo >= 0) {
                    out.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            val bytes = value[i].toString().encodeToByteArray()
            out.write(bytes)
            i++
        }
        return out.toByteArray().decodeToString()
    }

    private fun hexDigitValue(ch: Char): Int =
        when (ch) {
            in '0'..'9' -> ch - '0'
            in 'a'..'f' -> ch - 'a' + 10
            in 'A'..'F' -> ch - 'A' + 10
            else -> -1
        }
}

private const val HEX_DIGITS = "0123456789abcdef"
