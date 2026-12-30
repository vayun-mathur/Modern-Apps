package com.vayunmathur.appstore.data.installer

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.appstore.data.play.PlayFile
import com.vayunmathur.appstore.data.DownloadCache
import com.vayunmathur.library.network.NetworkClient
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * Downloads Play Store split APKs with resume support.
 *
 * There is deliberately no publisher-key check here and there cannot be one: Play App
 * Signing means Google holds the key, so nothing Play returns can be pinned to a
 * publisher. What integrity checking is possible happens in
 * [com.vayunmathur.appstore.data.security.InstallVerifier] just before install — package
 * identity, a single consistent signer across all splits, and continuity with the copy
 * already on the device.
 */
class PlayDownloader(
    private val context: Context
) {
    /** Holds download timeout constants for Play package downloads. */
    companion object {
        private const val TAG = "PlayDownloader"
        private const val CONNECT_TIMEOUT_MS = 30_000
        private const val READ_TIMEOUT_MS = 60_000
        private const val COPY_BUFFER_SIZE = 8192
        private const val HTTP_OK_MIN = 200
        private const val HTTP_OK_MAX = 299
        private const val HTTP_PARTIAL = 206
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_GONE = 410
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416

        /** Total attempts per file: the first try plus resumptions after a transport abort. */
        private const val MAX_DOWNLOAD_ATTEMPTS = 4

        /** Backoff between attempts, multiplied by the attempt that just failed. */
        private const val RETRY_BACKOFF_MS = 500L

        /** True only when a Range resume is safe: partial body for a non-empty .tmp. */
        internal fun resumesPartial(responseCode: Int, existingBytes: Long): Boolean =
            existingBytes > 0 && responseCode == HTTP_PARTIAL

        private val UNSAFE_FILE_CHARS = charArrayOf('/', '\\', '\u0000')

        /** Rejects server-supplied filenames that could escape the download directory. */
        internal fun safeFileName(name: String): String? {
            if (name.isBlank() || name == "." || name == "..") return null
            if (name.contains("..") || name.indexOfAny(UNSAFE_FILE_CHARS) >= 0) {
                return null
            }
            return name
        }
    }

    /** Signals that a Play download URL expired before the download finished. */
    class ExpiredUrlException(message: String) : java.io.IOException(message)

    /**
     * A transport-level abort (connection reset, premature EOF, no response) rather
     * than a protocol verdict: the one failure kind [downloadSingleFile] retries,
     * resuming from the bytes already in the .tmp file.
     */
    internal class TransportAbortException(cause: java.io.IOException) :
        java.io.IOException(cause.message, cause)

    /**
     * Download list of PlayFiles to cache dir, verify, and return local Files.
     */
    suspend fun downloadFiles(
        packageName: String,
        versionCode: Long,
        gplayFiles: List<PlayFile>,
        progressCallback: (Float) -> Unit = {}
    ): Result<List<File>> {
        return try {
            val baseDir = DownloadCache.playDir(context.cacheDir, packageName, versionCode)
                .apply { mkdirs() }
            val totalSize = gplayFiles.sumOf { it.size }.takeIf { it > 0 } ?: -1L
            var totalDownloaded = 0L
            val localFiles = mutableListOf<File>()

            val canonicalBase = baseDir.canonicalFile
            for ((index, gFile) in gplayFiles.withIndex()) {
                val rawName = gFile.name.takeIf { it.isNotBlank() } ?: "file_${index}.apk"
                val fileName = safeFileName(rawName)
                    ?: return Result.failure(SecurityException("Unsafe Play file name: $rawName"))
                val destFile = File(baseDir, fileName)
                val tmpFile = File(baseDir, "$fileName.tmp")
                if (destFile.canonicalFile.parentFile != canonicalBase ||
                    tmpFile.canonicalFile.parentFile != canonicalBase
                ) {
                    return Result.failure(SecurityException("Path traversal in Play file name: $rawName"))
                }

                if (isCachedComplete(destFile, gFile.size)) {
                    localFiles.add(destFile)
                    totalDownloaded += destFile.length()
                    continue
                }

                val result = downloadSingleFile(gFile, destFile, tmpFile) { bytesDownloaded ->
                    progressCallback(
                        overallProgress(index, gFile, bytesDownloaded, totalDownloaded, totalSize, gplayFiles.size)
                    )
                }

                val file = result.getOrElse { cause ->
                    return Result.failure(cause)
                }
                localFiles.add(file)
                totalDownloaded += file.length()
            }

            Result.success(localFiles)
        } catch (expected: java.io.IOException) {
            Log.error(TAG, "downloadFiles failed: ${expected.message}", expected)
            Result.failure(expected)
        } catch (expected: SecurityException) {
            Log.error(TAG, "downloadFiles failed: ${expected.message}", expected)
            Result.failure(expected)
        }
    }

    private fun isCachedComplete(destFile: File, expectedSize: Long): Boolean {
        if (!destFile.exists() || destFile.length() <= 0) return false
        return expectedSize <= 0 || destFile.length() == expectedSize
    }

    private fun overallProgress(
        index: Int,
        gFile: PlayFile,
        bytesDownloaded: Long,
        totalDownloaded: Long,
        totalSize: Long,
        fileCount: Int,
    ): Float {
        val overall = if (totalSize > 0) {
            (totalDownloaded + bytesDownloaded).toFloat() / totalSize
        } else {
            val fileFraction = if (gFile.size > 0) bytesDownloaded.toFloat() / gFile.size else 0f
            (index.toFloat() + fileFraction) / fileCount
        }
        return overall.coerceIn(0f, 1f)
    }

    /**
     * How waits between download attempts are slept. Production sleeps for real;
     * tests substitute a no-op so exercising the retry loop costs no wall-clock.
     */
    internal var sleeper: (Long) -> Unit = { millis ->
        try {
            Thread.sleep(millis)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw e
        }
    }

    private fun downloadSingleFile(
        gFile: PlayFile,
        destFile: File,
        tmpFile: File,
        progressCallback: (Long) -> Unit,
    ): Result<File> {
        val urlString = gFile.url.takeIf { it.isNotBlank() }
            ?: return Result.failure(java.io.IOException("Empty URL for ${gFile.name}"))
        // Play's CDN can abort a stream mid-body (SocketException: Software caused
        // connection abort) — seen on device installing com.ubercab.driver, where one
        // abort ended the whole install and the caller's cleanup then deleted the
        // partial .tmp, so a manual retry restarted from zero and aborted again.
        // Retry transport failures here instead, where the .tmp still exists: each
        // attempt resumes from its current length via the Range support below.
        // Only transport aborts are retried (marked with TransportAbortException):
        // protocol verdicts — an HTTP error status, an expired URL, a mismatched
        // Content-Range — are answers, not accidents, and stand as-is.
        var lastFailure: Result<File>? = null
        for (attempt in 1..MAX_DOWNLOAD_ATTEMPTS) {
            val result = downloadAttempt(urlString, gFile, destFile, tmpFile, progressCallback)
            if (result.isSuccess) return result
            if (result.exceptionOrNull() !is TransportAbortException) return result
            lastFailure = result
            if (attempt < MAX_DOWNLOAD_ATTEMPTS) sleeper(RETRY_BACKOFF_MS * attempt)
        }
        return lastFailure ?: Result.failure(java.io.IOException("Download failed for ${gFile.name}"))
    }

    private fun downloadAttempt(
        urlString: String,
        gFile: PlayFile,
        destFile: File,
        tmpFile: File,
        progressCallback: (Long) -> Unit,
    ): Result<File> {
        val existing = prepareTmpOffset(tmpFile, gFile.size)
        val conn = buildDownloadConnection(urlString, existing)
        val validationError = validateDownloadResponse(conn, tmpFile, existing)
        if (validationError != null) return validationError
        val append = resumesPartial(conn.responseCode, existing)
        return readAndPromote(conn, gFile, destFile, tmpFile, append, existing, progressCallback)
    }

    private fun prepareTmpOffset(tmpFile: File, declaredSize: Long): Long {
        // A stale .tmp at or beyond the declared size would trigger HTTP 416 on a Range
        // request; discard it so the download starts cleanly.
        val existing = if (tmpFile.exists()) tmpFile.length() else 0L
        if (existing > 0 && declaredSize > 0 && existing >= declaredSize) {
            tmpFile.delete()
            return 0L
        }
        return existing
    }

    private fun buildDownloadConnection(urlString: String, existing: Long): HttpURLConnection {
        val rawConn = URL(urlString).openConnection()
        val sslSocketFactory = NetworkClient.defaultSslSocketFactory
        if (sslSocketFactory != null && rawConn is HttpsURLConnection) {
            rawConn.sslSocketFactory = sslSocketFactory
        }
        return (rawConn as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            useCaches = false
            if (existing > 0) {
                setRequestProperty("Range", "bytes=$existing-")
            }
        }
    }

    private fun validateDownloadResponse(
        conn: HttpURLConnection,
        tmpFile: File,
        existing: Long,
    ): Result<File>? {
        val code = openConnection(conn) ?: return Result.failure(
            TransportAbortException(java.io.IOException("No response")),
        )
        if (code == HTTP_RANGE_NOT_SATISFIABLE) {
            tmpFile.delete()
            conn.disconnect()
            return Result.failure(java.io.IOException("HTTP $code"))
        }
        if (code !in HTTP_OK_MIN..HTTP_OK_MAX && code != HTTP_PARTIAL) {
            conn.disconnect()
            return expiredOrFailed(code)
        }
        // Resume only on a real partial response whose Content-Range starts at our offset.
        // A server (or CDN) that ignores Range answers 200 with the whole body; appending
        // that (or a mismatched byte range) to .tmp corrupts the file.
        if (resumesPartial(code, existing)) {
            val rangeHeader = conn.getHeaderField("Content-Range")
            if (rangeHeader != null && !rangeHeader.startsWith("bytes $existing-")) {
                tmpFile.delete()
                conn.disconnect()
                return Result.failure(java.io.IOException("Unexpected Content-Range: $rangeHeader"))
            }
        }
        return null
    }

    private fun readAndPromote(
        conn: HttpURLConnection,
        gFile: PlayFile,
        destFile: File,
        tmpFile: File,
        append: Boolean,
        existing: Long,
        progressCallback: (Long) -> Unit,
    ): Result<File> {
        val input = openInput(conn)
            ?: return Result.failure(
                TransportAbortException(java.io.IOException("Empty body")),
            )
        return try {
            streamToTmp(input, tmpFile, if (append) existing else 0L, progressCallback)
            if (gFile.size > 0 && tmpFile.length() != gFile.size) {
                throw java.io.IOException(
                    "${destFile.name} downloaded ${tmpFile.length()} bytes, expected ${gFile.size}",
                )
            }
            promoteTmp(tmpFile, destFile)
            Result.success(destFile)
        } catch (expected: TransportAbortException) {
            Result.failure(expected)
        } catch (expected: java.io.IOException) {
            // Everything thrown while streaming or size-checking the body is a
            // transport abort (or a short body a resumed attempt can complete):
            // mark it retryable, keeping the original as the cause.
            Result.failure(TransportAbortException(expected))
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnection(conn: HttpURLConnection): Int? {
        return try {
            conn.responseCode
        } catch (expected: java.io.IOException) {
            conn.disconnect()
            null
        }
    }

    private fun openInput(conn: HttpURLConnection): java.io.InputStream? {
        return try {
            conn.inputStream
        } catch (_: java.io.IOException) {
            conn.disconnect()
            null
        }
    }

    private fun expiredOrFailed(code: Int): Result<File> {
        return if (code == HTTP_FORBIDDEN || code == HTTP_GONE) {
            Result.failure(ExpiredUrlException("URL expired $code"))
        } else {
            Result.failure(java.io.IOException("HTTP $code"))
        }
    }

    private fun streamToTmp(
        input: java.io.InputStream,
        tmpFile: File,
        existing: Long,
        progressCallback: (Long) -> Unit,
    ) {
        val output = java.io.FileOutputStream(tmpFile, existing > 0)
        var downloaded = existing
        output.use { out ->
            input.use { inp ->
                val buffer = ByteArray(COPY_BUFFER_SIZE)
                var read: Int
                while (inp.read(buffer).also { read = it } != -1) {
                    out.write(buffer, 0, read)
                    downloaded += read
                    progressCallback(downloaded)
                }
            }
        }
    }

    private fun promoteTmp(tmpFile: File, destFile: File) {
        if (!tmpFile.exists()) {
            throw java.io.IOException("Missing temporary file ${tmpFile.name}")
        }
        if (destFile.exists()) destFile.delete()
        if (!tmpFile.renameTo(destFile)) {
            throw java.io.IOException("Could not promote ${tmpFile.name} to ${destFile.name}")
        }
    }
}
