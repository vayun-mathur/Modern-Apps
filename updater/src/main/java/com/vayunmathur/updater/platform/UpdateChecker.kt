package com.vayunmathur.updater.platform

import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.updater.domain.OtaArtifacts
import com.vayunmathur.updater.domain.UpdateComparison
import com.vayunmathur.updater.domain.UpdateMetadata
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection

private const val TAG = "UpdateChecker"

/** Give up rather than hold a background job open on a captive portal. */
private const val CONNECT_TIMEOUT_MS = 15_000
private const val READ_TIMEOUT_MS = 15_000

/** Upper bound on a single metadata line so a hostile/captive-portal response cannot OOM. */
private const val MAX_METADATA_LINE_BYTES = 4096
private const val BYTE_LF = '\n'.code
private const val BYTE_CR = '\r'.code

/**
 * Reads the metadata line for this device from the OTA server.
 *
 * MAOS has one channel. `stable` is a constant here rather than a setting because there is
 * nothing to choose between — the publish side still supports channels (`build-maos.sh -c`), so
 * the plumbing exists if a second one is ever wanted, but it is not reachable from the UI.
 */
object UpdateChecker {
    private const val CHANNEL = "stable"

    /** Test seam: replaces opening the HTTPS connection. Null means the real [URL] connection. */
    internal var connectionOverride: ((url: String) -> HttpsURLConnection)? = null

    /** The result of one check. Every failure is a value, not an exception. */
    sealed interface Result {
        /** A build newer than the running one is available. */
        data class Available(
            val metadata: UpdateMetadata,
        ) : Result

        /** The server answered and there is nothing newer. */
        data object UpToDate : Result

        /** Could not reach or could not understand the server. Try again later. */
        data class Failed(
            val reason: String,
        ) : Result
    }

    fun check(): Result {
        val current =
            SystemBuild.current()
                ?: return Result.Failed("cannot read the running build")
        val device = SystemBuild.device()
        if (device.isEmpty() || !OtaArtifacts.isSafePathSegment(device)) {
            return Result.Failed("cannot read the device name")
        }

        val url = "${SystemBuild.otaServer()}/$device-$CHANNEL"
        val body = fetch(url) ?: return Result.Failed("could not reach $url")

        val metadata =
            UpdateMetadata.parse(body)
                ?: return Result.Failed("server did not return a metadata line")

        return if (UpdateComparison.isNewer(current, metadata)) {
            Result.Available(metadata)
        } else {
            Result.UpToDate
        }
    }

    /**
     * Fetch the metadata body, or null on any failure.
     *
     * HTTPS only, and deliberately not following a redirect to plain HTTP: the signature check
     * on the payload is the real security boundary, but there is no reason to let the metadata
     * be tampered with either. A 404 is normal — it means no release has been published for
     * this device yet.
     */
    private fun fetch(url: String): String? =
        runCatching {
            val connection = openHttps(url) ?: return null
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            try {
                when (val code = connection.responseCode) {
                    HttpURLConnection.HTTP_OK ->
                        connection.inputStream.use { readBoundedFirstLine(it) }

                    HttpURLConnection.HTTP_NOT_FOUND -> {
                        Log.status(TAG, "no release published for this device yet")
                        null
                    }

                    else -> {
                        Log.status(TAG, "OTA server returned HTTP $code")
                        null
                    }
                }
            } finally {
                connection.disconnect()
            }
        }.onFailure { Log.status(TAG, "metadata fetch failed", it) }.getOrNull()

    private fun openHttps(url: String): HttpsURLConnection? {
        connectionOverride?.let { return it(url) }
        val parsed = URL(url)
        if (!parsed.protocol.equals("https", ignoreCase = true)) {
            Log.status(TAG, "refusing a non-HTTPS OTA URL")
            return null
        }
        val connection = parsed.openConnection() as? HttpsURLConnection
        if (connection == null) {
            Log.status(TAG, "refusing a non-HTTPS OTA URL")
            return null
        }
        NetworkClient.defaultSslSocketFactory?.let { connection.sslSocketFactory = it }
        return connection
    }

    /** Reads the first line up to [MAX_METADATA_LINE_BYTES]; returns null if exceeded. */
    private fun readBoundedFirstLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        var next = input.read()
        while (next >= 0 && next != BYTE_LF && next != BYTE_CR) {
            if (out.size() >= MAX_METADATA_LINE_BYTES) {
                Log.status(TAG, "metadata line exceeded $MAX_METADATA_LINE_BYTES bytes")
                return null
            }
            out.write(next)
            next = input.read()
        }
        return out.toString(Charsets.UTF_8.name())
    }
}
