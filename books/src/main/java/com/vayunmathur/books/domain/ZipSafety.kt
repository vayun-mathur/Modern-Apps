package com.vayunmathur.books.domain

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Pure JVM ZIP-slip and zip-bomb validation helpers shared by [EpubParser] and [CbzParser].
 *
 * Every archive entry path is normalized and checked for path traversal (`..`), leading slashes,
 * Windows drive prefixes, null bytes, and excessive decompressed size before any bytes are read.
 */
object ZipSafety {
    /** Maximum number of entries allowed in a single archive. */
    const val MAX_ARCHIVE_ENTRIES = 10_000

    /** Default upper bound for XML/XHTML text entries (8 MiB). */
    const val MAX_TEXT_ENTRY_BYTES = 8L * 1024L * 1024L

    /** Default upper bound for comic/book image entries (32 MiB). */
    const val MAX_IMAGE_ENTRY_BYTES = 32L * 1024L * 1024L

    private const val BUFFER_SIZE = 8192

    /**
     * Normalizes a ZIP entry path and rejects path traversal, absolute paths, drive letters,
     * control characters, or empty paths. Returns `null` when unsafe.
     */
    fun sanitizeZipEntryPath(rawEntryName: String): String? {
        if (rawEntryName.isEmpty() || rawEntryName.contains('\u0000')) return null
        val unified = rawEntryName.replace('\\', '/')
        if (unified.startsWith("/") || hasDrivePrefix(unified)) return null
        val segments = ArrayDeque<String>()
        for (segment in unified.split('/')) {
            when {
                segment.isEmpty() || segment == "." -> continue
                segment == ".." -> return null
                else -> segments.addLast(segment)
            }
        }
        return if (segments.isEmpty()) null else segments.joinToString("/")
    }

    /**
     * Resolves an OPF/XHTML relative [href] against [baseDir] inside an archive, stripping
     * `#fragment` and `?query` components and rejecting any path that escapes the archive root.
     */
    fun resolveRelativePath(
        baseDir: String,
        href: String,
    ): String? {
        val stripped = href.substringBefore('#').substringBefore('?').trim()
        if (stripped.isEmpty()) return null
        val decoded = decodePercentSafe(stripped)
        val unified = decoded.replace('\\', '/')
        if (decoded.contains('\u0000') || hasDrivePrefix(unified) || unified.contains("://")) return null
        val combined =
            when {
                unified.startsWith("/") -> unified.removePrefix("/")
                baseDir.isEmpty() -> unified
                else -> "$baseDir/$unified"
            }
        return normalizeSegments(combined)
    }

    private fun normalizeSegments(combined: String): String? {
        val stack = ArrayDeque<String>()
        for (segment in combined.split('/')) {
            when {
                segment.isEmpty() || segment == "." -> continue
                segment == ".." -> {
                    if (stack.isEmpty()) return null
                    stack.removeLast()
                }
                else -> stack.addLast(segment)
            }
        }
        return if (stack.isEmpty()) null else stack.joinToString("/")
    }

    /** Parent directory portion of a normalized archive path, or `""` for root-level entries. */
    fun parentDir(normalizedPath: String): String {
        val idx = normalizedPath.lastIndexOf('/')
        return if (idx < 0) "" else normalizedPath.substring(0, idx)
    }

    /**
     * Validates that every non-directory entry in [zipFile] has a safe path and that the total
     * entry count does not exceed [MAX_ARCHIVE_ENTRIES].
     */
    fun validateZipEntries(zipFile: ZipFile): Boolean {
        var count = 0
        val entries = zipFile.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            count++
            if (count > MAX_ARCHIVE_ENTRIES) return false
            if (entry.isDirectory) {
                val trimmed = entry.name.trimEnd('/', '\\')
                if (trimmed.isNotEmpty() && sanitizeZipEntryPath(trimmed) == null) return false
            } else if (sanitizeZipEntryPath(entry.name) == null) {
                return false
            }
        }
        return count > 0
    }

    /**
     * Reads [entryName] from [zipFile] up to [maxBytes], returning `null` if the path is unsafe,
     * missing, exceeds [maxBytes], or cannot be read.
     */
    fun readBoundedEntryBytes(
        zipFile: ZipFile,
        entryName: String,
        maxBytes: Long,
    ): ByteArray? {
        val safePath = sanitizeZipEntryPath(entryName) ?: return null
        val entry = findEntry(zipFile, safePath) ?: return null
        if (entry.isDirectory) return null
        if (entry.size > maxBytes) return null
        return try {
            readStreamBounded(zipFile, entry, maxBytes)
        } catch (_: IOException) {
            null
        }
    }

    private fun readStreamBounded(
        zipFile: ZipFile,
        entry: ZipEntry,
        maxBytes: Long,
    ): ByteArray? {
        zipFile.getInputStream(entry).use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(BUFFER_SIZE)
            var total = 0L
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) return null
                out.write(buf, 0, read)
            }
            return out.toByteArray()
        }
    }

    private fun findEntry(
        zipFile: ZipFile,
        safePath: String,
    ): ZipEntry? {
        zipFile.getEntry(safePath)?.let { return it }
        val entries = zipFile.entries()
        while (entries.hasMoreElements()) {
            val candidate = entries.nextElement()
            if (!candidate.isDirectory && sanitizeZipEntryPath(candidate.name) == safePath) {
                return candidate
            }
        }
        return null
    }

    private fun hasDrivePrefix(path: String): Boolean = path.length >= 2 && path[0].isLetter() && path[1] == ':'

    private fun decodePercentSafe(value: String): String {
        if (!value.contains('%')) return value
        return try {
            URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        } catch (_: IllegalArgumentException) {
            value
        }
    }
}
