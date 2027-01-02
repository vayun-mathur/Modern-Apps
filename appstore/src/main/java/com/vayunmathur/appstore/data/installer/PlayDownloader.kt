package com.vayunmathur.appstore.data.installer

import android.content.Context
import com.vayunmathur.appstore.data.DownloadCache
import com.vayunmathur.appstore.data.play.PlayDownloadFile
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory

/**
 * Downloads on-demand proprietary split APKs served from `static.maproj.org` under
 * Android's OS-enforced `network_security_config.xml` (`TrustTier.FIRST_PARTY`)
 * with Range resume support and path-traversal protection.
 *
 * Integrity checking happens immediately after download: every file's SHA-256 is verified
 * against the server response and [com.vayunmathur.appstore.data.security.InstallVerifier]
 * checks package identity, consistent signers across splits, and continuity with any
 * installed copy before Android's `PackageInstaller` sees the files.
 */
class PlayDownloader(
    private val context: Context,
    private val sslSocketFactoryOverride: SSLSocketFactory? = null,
) {
    /** Holds download timeout constants and helpers for split APK downloads. */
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
        internal fun resumesPartial(
            responseCode: Int,
            existingBytes: Long,
        ): Boolean = existingBytes > 0 && responseCode == HTTP_PARTIAL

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

    /** Signals that a download URL expired before the download finished. */
    class ExpiredUrlException(
        message: String,
    ) : java.io.IOException(message)

    /**
     * A transport-level abort (connection reset, premature EOF, no response) rather
     * than a protocol verdict: the one failure kind [downloadSingleFile] retries,
     * resuming from the bytes already in the .tmp file.
     */
    internal class TransportAbortException(
        cause: java.io.IOException,
    ) : java.io.IOException(cause.message, cause)

    /**
     * Download list of [PlayDownloadFile] entries to cache dir and return local [File]s.
     */
    suspend fun downloadFiles(
        packageName: String,
        versionCode: Long,
        files: List<PlayDownloadFile>,
        progressCallback: (Float) -> Unit = {},
    ): Result<List<File>> =
        try {
            val baseDir =
                DownloadCache
                    .playDir(context.cacheDir, packageName, versionCode)
                    .apply { mkdirs() }
            val totalSize = files.sumOf { it.sizeBytes }.takeIf { it > 0 } ?: -1L
            var totalDownloaded = 0L
            val localFiles = mutableListOf<File>()

            val canonicalBase = baseDir.canonicalFile
            for ((index, dFile) in files.withIndex()) {
                val rawName = dFile.name.takeIf { it.isNotBlank() } ?: "file_$index.apk"
                val fileName =
                    safeFileName(rawName)
                        ?: return Result.failure(SecurityException("Unsafe download file name: $rawName"))
                val destFile = File(baseDir, fileName)
                val tmpFile = File(baseDir, "$fileName.tmp")
                if (destFile.canonicalFile.parentFile != canonicalBase ||
                    tmpFile.canonicalFile.parentFile != canonicalBase
                ) {
                    return Result.failure(SecurityException("Path traversal in download file name: $rawName"))
                }

                if (isCachedComplete(destFile, dFile.sizeBytes)) {
                    localFiles.add(destFile)
                    totalDownloaded += destFile.length()
                    continue
                }

                val result =
                    downloadSingleFile(dFile, destFile, tmpFile) { bytesDownloaded ->
                        progressCallback(
                            overallProgress(index, dFile, bytesDownloaded, totalDownloaded, totalSize, files.size),
                        )
                    }

                val file =
                    result.getOrElse { cause ->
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

    private fun isCachedComplete(
        destFile: File,
        expectedSize: Long,
    ): Boolean {
        if (!destFile.exists() || destFile.length() <= 0) return false
        return expectedSize <= 0 || destFile.length() == expectedSize
    }

    private fun overallProgress(
        index: Int,
        dFile: PlayDownloadFile,
        bytesDownloaded: Long,
        totalDownloaded: Long,
        totalSize: Long,
        fileCount: Int,
    ): Float {
        val overall =
            if (totalSize > 0) {
                (totalDownloaded + bytesDownloaded).toFloat() / totalSize
            } else {
                val fileFraction = if (dFile.sizeBytes > 0) bytesDownloaded.toFloat() / dFile.sizeBytes else 0f
                (index.toFloat() + fileFraction) / fileCount
            }
        return overall.coerceIn(0f, 1f)
    }

    /** Connect timeout for download requests; tests may lower this to exercise timeouts quickly. */
    internal var connectTimeoutMs: Int = CONNECT_TIMEOUT_MS

    /** Read timeout for download requests; tests may lower this to exercise timeouts quickly. */
    internal var readTimeoutMs: Int = READ_TIMEOUT_MS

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
        dFile: PlayDownloadFile,
        destFile: File,
        tmpFile: File,
        progressCallback: (Long) -> Unit,
    ): Result<File> {
        val urlString =
            dFile.url.takeIf { it.isNotBlank() }
                ?: return Result.failure(java.io.IOException("Empty URL for ${dFile.name}"))
        var lastCause: Throwable? = null
        for (attempt in 1..MAX_DOWNLOAD_ATTEMPTS) {
            val result = downloadAttempt(urlString, dFile, destFile, tmpFile, progressCallback)
            if (result.isSuccess) return result
            val error = result.exceptionOrNull()
            if (error !is TransportAbortException) {
                Log.status(
                    TAG,
                    "Download failed for ${dFile.name} on attempt $attempt/$MAX_DOWNLOAD_ATTEMPTS: " +
                        describeFailure(error),
                    error,
                )
                return result
            }
            val realCause = error.cause ?: error
            Log.status(
                TAG,
                "Download attempt $attempt/$MAX_DOWNLOAD_ATTEMPTS failed for ${dFile.name}: " +
                    describeFailure(realCause),
                realCause,
            )
            lastCause = realCause
            if (attempt < MAX_DOWNLOAD_ATTEMPTS) sleeper(RETRY_BACKOFF_MS * attempt)
        }
        return Result.failure(lastCause ?: java.io.IOException("Download failed for ${dFile.name}"))
    }

    private fun downloadAttempt(
        urlString: String,
        dFile: PlayDownloadFile,
        destFile: File,
        tmpFile: File,
        progressCallback: (Long) -> Unit,
    ): Result<File> {
        val existing = prepareTmpOffset(tmpFile, dFile.sizeBytes)
        val conn = buildDownloadConnection(urlString, existing)
        val code =
            openConnection(conn).getOrElse { cause ->
                return Result.failure(TransportAbortException(asIoException(cause)))
            }
        val validationError = validateDownloadResponse(conn, code, tmpFile, existing)
        if (validationError != null) return validationError
        val append = resumesPartial(code, existing)
        return readAndPromote(conn, dFile, destFile, tmpFile, append, existing, progressCallback)
    }

    private fun prepareTmpOffset(
        tmpFile: File,
        declaredSize: Long,
    ): Long {
        val existing = if (tmpFile.exists()) tmpFile.length() else 0L
        if (existing > 0 && declaredSize > 0 && existing >= declaredSize) {
            tmpFile.delete()
            return 0L
        }
        return existing
    }

    private fun buildDownloadConnection(
        urlString: String,
        existing: Long,
    ): HttpURLConnection {
        val rawConn = URL(urlString).openConnection()
        if (rawConn is HttpsURLConnection) {
            val sslSocketFactory = sslSocketFactoryOverride ?: NetworkClient.defaultSslSocketFactory
            if (sslSocketFactory != null) {
                rawConn.sslSocketFactory = sslSocketFactory
            }
        }
        return (rawConn as HttpURLConnection).apply {
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = true
            useCaches = false
            if (existing > 0) {
                setRequestProperty("Range", "bytes=$existing-")
            }
        }
    }

    private fun validateDownloadResponse(
        conn: HttpURLConnection,
        code: Int,
        tmpFile: File,
        existing: Long,
    ): Result<File>? {
        if (code == HTTP_RANGE_NOT_SATISFIABLE) {
            tmpFile.delete()
            conn.disconnect()
            return Result.failure(java.io.IOException("HTTP $code"))
        }
        if (code !in HTTP_OK_MIN..HTTP_OK_MAX && code != HTTP_PARTIAL) {
            conn.disconnect()
            return expiredOrFailed(code)
        }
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
        dFile: PlayDownloadFile,
        destFile: File,
        tmpFile: File,
        append: Boolean,
        existing: Long,
        progressCallback: (Long) -> Unit,
    ): Result<File> {
        val input =
            openInput(conn).getOrElse { cause ->
                return Result.failure(TransportAbortException(asIoException(cause)))
            }
        return try {
            streamToTmp(input, tmpFile, if (append) existing else 0L, progressCallback)
            if (dFile.sizeBytes > 0 && tmpFile.length() != dFile.sizeBytes) {
                throw java.io.IOException(
                    "${destFile.name} downloaded ${tmpFile.length()} bytes, expected ${dFile.sizeBytes}",
                )
            }
            promoteTmp(tmpFile, destFile)
            Result.success(destFile)
        } catch (expected: TransportAbortException) {
            Result.failure(expected)
        } catch (expected: java.io.IOException) {
            Result.failure(TransportAbortException(expected))
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnection(conn: HttpURLConnection): Result<Int> =
        try {
            Result.success(conn.responseCode)
        } catch (expected: java.io.IOException) {
            conn.disconnect()
            Result.failure(expected)
        }

    private fun openInput(conn: HttpURLConnection): Result<java.io.InputStream> =
        try {
            val stream: java.io.InputStream? = conn.inputStream
            if (stream != null) {
                Result.success(stream)
            } else {
                conn.disconnect()
                Result.failure(java.io.IOException("Empty response stream"))
            }
        } catch (expected: java.io.IOException) {
            conn.disconnect()
            Result.failure(expected)
        }

    private fun asIoException(cause: Throwable): java.io.IOException =
        cause as? java.io.IOException ?: java.io.IOException(cause)

    private fun describeFailure(error: Throwable?): String {
        if (error == null) return "unknown error"
        val name = error.javaClass.simpleName.ifBlank { error.javaClass.name }
        val msg = error.message?.takeIf { it.isNotBlank() }
        return if (msg != null) "$name: $msg" else name
    }

    private fun expiredOrFailed(code: Int): Result<File> =
        if (code == HTTP_FORBIDDEN || code == HTTP_GONE) {
            Result.failure(ExpiredUrlException("URL expired $code"))
        } else {
            Result.failure(java.io.IOException("HTTP $code"))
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

    private fun promoteTmp(
        tmpFile: File,
        destFile: File,
    ) {
        if (!tmpFile.exists()) {
            throw java.io.IOException("Missing temporary file ${tmpFile.name}")
        }
        if (destFile.exists()) destFile.delete()
        if (!tmpFile.renameTo(destFile)) {
            throw java.io.IOException("Could not promote ${tmpFile.name} to ${destFile.name}")
        }
    }
}
