package com.vayunmathur.podcasts.network

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * Package-internal file validation, SHA-256 verification, gzip decompression, and atomic
 * staging helpers used by [Networking.downloadSearchIndex].
 */
internal object SearchIndexStaging {
    private const val BUFFER_BYTES = 32 * 1024
    private const val GZIP_MAGIC_0 = 0x1F.toByte()
    private const val GZIP_MAGIC_1 = 0x8B.toByte()

    /** Validates that [url] is an HTTPS URL hosted strictly on [allowedHost]. */
    fun requireStaticFirstPartyHttps(
        url: String,
        allowedHost: String,
    ): String {
        val trimmed = url.trim()
        val uri =
            runCatching { URI(trimmed) }.getOrNull()
                ?: throw IOException("Invalid offline search archive URL")
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            !uri.host.equals(allowedHost, ignoreCase = true)
        ) {
            throw IOException("Refusing non-first-party search archive URL: $trimmed")
        }
        return trimmed
    }

    /** Ensures the parent directory of [destFile] exists and is writable. */
    fun ensureParentDir(destFile: File): File {
        val parent = destFile.parentFile ?: throw IOException("Missing destination directory")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("Could not create search index directory: ${parent.absolutePath}")
        }
        return parent
    }

    /** Verifies [actualBytes] against [expectedHex] when non-blank; throws [IOException] on mismatch. */
    fun verifySha256(
        actualBytes: ByteArray,
        expectedHex: String?,
    ) {
        val expected = expectedHex?.trim()?.lowercase(Locale.US).orEmpty()
        if (expected.isEmpty()) return
        val actual = actualBytes.joinToString("") { "%02x".format(Locale.US, it) }
        if (actual != expected) {
            throw IOException("Offline search index SHA-256 checksum mismatch")
        }
    }

    /** Transparently gunzips [rawPart] into [finalPart] when gzip magic is present, else moves as-is. */
    suspend fun prepareSqliteFile(
        rawPart: File,
        finalPart: File,
        ioDispatcher: CoroutineDispatcher,
    ) = withContext(ioDispatcher) {
        val header = ByteArray(2)
        val read = rawPart.inputStream().use { it.read(header) }
        val isGzip = read == 2 && header[0] == GZIP_MAGIC_0 && header[1] == GZIP_MAGIC_1
        if (isGzip) {
            GZIPInputStream(rawPart.inputStream()).use { gz ->
                copyStream(gz, finalPart)
            }
        } else {
            replaceAtomically(rawPart, finalPart)
        }
    }

    /** Atomically replaces [target] with [source], falling back to copy + delete across filesystems. */
    fun replaceAtomically(
        source: File,
        target: File,
    ) {
        if (target.exists() && !target.delete()) {
            throw IOException("Could not replace existing search index file")
        }
        if (!source.renameTo(target)) {
            source.copyTo(target, overwrite = true)
            source.delete()
        }
    }

    private fun copyStream(
        input: InputStream,
        outputFile: File,
    ) {
        val buf = ByteArray(BUFFER_BYTES)
        FileOutputStream(outputFile).use { out ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.fd.sync()
        }
    }
}
