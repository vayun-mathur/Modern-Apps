package com.vayunmathur.recipes.network

import android.content.Context
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.recipes.domain.ArchiveManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/**
 * Sole public network entry point for `:recipes`.
 *
 * Pinned strictly to [TrustBundle.FIRST_PARTY] (`data.maproj.org`) to fetch the offline
 * recipe archive manifest and stream the `.marecipes` SQLite + FTS5 dataset.
 */
object Networking {
    /** Manifest URL describing the latest downloadable offline recipe archive. */
    const val MANIFEST_URL = "https://data.maproj.org/recipes/v1/manifest.json"
    private const val ALLOWED_HOST = "data.maproj.org"
    private const val BUFFER_BYTES = 32 * 1024
    private const val GZIP_MAGIC_0 = 0x1F.toByte()
    private const val GZIP_MAGIC_1 = 0x8B.toByte()
    private const val CONNECT_TIMEOUT_MS = 15_000L
    private const val READ_TIMEOUT_MS = 60_000L

    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    /** Configures [NetworkClient] with the first-party pinned trust bundle. */
    fun init(context: Context) {
        NetworkClient.init(context.applicationContext, TrustBundle.FIRST_PARTY)
    }

    /** Fetches and parses the latest offline recipe archive [ArchiveManifest]. */
    suspend fun fetchManifest(): ArchiveManifest {
        val response = NetworkClient.performRequest(MANIFEST_URL)
        if (!response.isSuccess) {
            throw IOException("Archive manifest HTTP ${response.status}: ${response.statusMessage}")
        }
        val manifest = json.decodeFromString(ArchiveManifest.serializer(), response.body)
        requireFirstPartyHttps(manifest.url)
        return manifest
    }

    /**
     * Streams the archive from [url] to a `.part` sibling, verifies optional [expectedSha256]
     * over the downloaded bytes, decompresses gzip transparently if needed, and atomically
     * moves the completed SQLite file into [destFile].
     */
    suspend fun downloadArchive(
        url: String,
        destFile: File,
        expectedSha256: String?,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ) {
        requireFirstPartyHttps(url)
        val parent = ensureParentDir(destFile)
        val rawPart = File(parent, "${destFile.name}.download.part")
        val finalPart = File(parent, "${destFile.name}.part")
        rawPart.delete()
        finalPart.delete()

        val digest = MessageDigest.getInstance("SHA-256")
        try {
            streamToFile(url, rawPart, digest, onProgress)
            verifySha256(digest.digest(), expectedSha256)
            prepareSqliteFile(rawPart, finalPart)
            replaceAtomically(finalPart, destFile)
        } finally {
            rawPart.delete()
            finalPart.delete()
        }
    }

    private fun ensureParentDir(destFile: File): File {
        val parent = destFile.parentFile ?: throw IOException("Missing destination directory")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("Could not create archive directory: ${parent.absolutePath}")
        }
        return parent
    }

    private suspend fun streamToFile(
        url: String,
        rawPart: File,
        digest: MessageDigest,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ) {
        var downloaded = 0L
        val response =
            NetworkClient.stream(
                url = url,
                connectTimeoutMs = CONNECT_TIMEOUT_MS,
                readTimeoutMs = READ_TIMEOUT_MS,
            ) { stream, resp ->
                if (!resp.isSuccess || stream == null) {
                    throw IOException("Archive download failed (HTTP ${resp.status})")
                }
                val total = resp.contentLength ?: -1L
                val buf = ByteArray(BUFFER_BYTES)
                FileOutputStream(rawPart).use { out ->
                    while (true) {
                        val n = stream.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        downloaded += n
                        onProgress(downloaded, total)
                    }
                    out.fd.sync()
                }
            }
        if (!response.isSuccess) {
            throw IOException("Archive download failed (HTTP ${response.status})")
        }
    }

    /** Validates that [url] is an HTTPS URL hosted on `data.maproj.org`. */
    internal fun requireFirstPartyHttps(url: String) {
        val uri =
            runCatching { URI(url) }.getOrNull()
                ?: throw IOException("Invalid archive URL")
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            !uri.host.equals(ALLOWED_HOST, ignoreCase = true)
        ) {
            throw IOException("Refusing non-first-party archive URL: $url")
        }
    }

    private fun verifySha256(
        actualBytes: ByteArray,
        expectedHex: String?,
    ) {
        val expected = expectedHex?.trim()?.lowercase().orEmpty()
        if (expected.isEmpty()) return
        val actual = actualBytes.joinToString("") { "%02x".format(it) }
        if (actual != expected) {
            throw IOException("Archive checksum mismatch")
        }
    }

    private suspend fun prepareSqliteFile(
        rawPart: File,
        finalPart: File,
    ) = withContext(Dispatchers.IO) {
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

    private fun replaceAtomically(
        source: File,
        target: File,
    ) {
        if (target.exists() && !target.delete()) {
            throw IOException("Could not replace existing archive file")
        }
        if (!source.renameTo(target)) {
            source.copyTo(target, overwrite = true)
            source.delete()
        }
    }
}
