package com.vayunmathur.library.wearlink.conduit

import java.io.File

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
        const val DEFAULT_MAX_ITEMS = 256
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 16L * 1024 * 1024
    }

    /** Store [body] as the latest item for (appId, path), evicting oldest past the caps. */
    @Synchronized
    fun put(
        appId: String,
        path: String,
        body: ByteArray,
    ) {
        if (appId.isEmpty() || body.size > maxTotalBytes) return
        dir.mkdirs()
        val target = fileFor(appId, path)
        val tmp = File(dir, target.name + ".tmp")
        tmp.writeBytes(body)
        tmp.renameTo(target)
        target.setLastModified(System.currentTimeMillis())
        evict()
    }

    /** Every stored item, for restoring the router cache at host start. */
    @Synchronized
    fun load(): Map<Pair<String, String>, ByteArray> {
        if (!dir.isDirectory) return emptyMap()
        val result = linkedMapOf<Pair<String, String>, ByteArray>()
        for (file in itemFiles()) {
            val key = keyOf(file) ?: continue
            runCatching { result[key] = file.readBytes() }
        }
        return result
    }

    private fun evict() {
        val files = itemFiles().sortedBy { it.lastModified() }
        var totalBytes = files.sumOf { it.length() }
        var count = files.size
        for (file in files) {
            if (count <= maxItems && totalBytes <= maxTotalBytes) break
            totalBytes -= file.length()
            count--
            file.delete()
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

    /** Filesystem-safe one-way-safe encoding: anything outside [a-zA-Z0-9._-] is %-escaped. */
    private fun encode(value: String): String =
        buildString {
            for (ch in value) {
                if (ch.isLetterOrDigit() || ch == '.' || ch == '_' || ch == '-') {
                    append(ch)
                } else {
                    append('%').append(ch.code.toString(16).padStart(2, '0'))
                }
            }
        }

    private fun decode(value: String): String =
        buildString {
            var i = 0
            while (i < value.length) {
                if (value[i] == '%' && i + 2 <= value.lastIndex) {
                    val hex = value.substring(i + 1, i + 3).toIntOrNull(16)
                    if (hex != null) {
                        append(hex.toChar())
                        i += 3
                        continue
                    }
                }
                append(value[i])
                i++
            }
        }
}
