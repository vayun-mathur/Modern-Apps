package com.vayunmathur.cast.tv.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.vayunmathur.cast.protocol.ContentSession
import com.vayunmathur.cast.protocol.EphemeralTls
import com.vayunmathur.cast.protocol.MediaProxy
import com.vayunmathur.cast.protocol.ProtocolBase64
import com.vayunmathur.library.log.Log
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

private const val TAG = "ArtworkFetcher"

private const val MIN_PORT = 1
private const val MAX_PORT = 65_535
private const val MAX_HOST_LENGTH = 255
private const val MAX_TOKEN_LENGTH = 256
private const val MAX_RESOURCE_ID_LENGTH = 512
internal const val MAX_PEER_LABEL_LENGTH = 120

private val ALLOWED_HOST_EXTRA_CHARS = setOf('.', '-', ':', '[', ']', '%')
private val FORBIDDEN_TOKEN_CHARS = setOf('/', '?', '#', '@', '\\')
private val FORBIDDEN_RESOURCE_CHARS = setOf('?', '#', '@', '\\')

/** Validates that a peer-supplied proxy endpoint has a safe host, port, and capability token. */
internal fun isValidProxySession(session: ContentSession): Boolean =
    session.port in MIN_PORT..MAX_PORT &&
        isValidProxyHost(session.host) &&
        isValidProxyToken(session.token)

private fun isValidProxyHost(host: String): Boolean =
    host.isNotBlank() &&
        host.length <= MAX_HOST_LENGTH &&
        host.all { it.isLetterOrDigit() || it in ALLOWED_HOST_EXTRA_CHARS }

private fun isValidProxyToken(token: String): Boolean =
    token.isNotBlank() &&
        token.length <= MAX_TOKEN_LENGTH &&
        token.none { it.isISOControl() || it.isWhitespace() || it in FORBIDDEN_TOKEN_CHARS }

/** Validates a peer-supplied proxy resource id against traversal, query/fragment injection, and control chars. */
internal fun isValidResourceId(resourceId: String): Boolean {
    if (resourceId.isBlank() || resourceId.length > MAX_RESOURCE_ID_LENGTH) return false
    if (resourceId.startsWith('/') || resourceId.endsWith('/')) return false
    if (resourceId.any { it.isISOControl() || it.isWhitespace() || it in FORBIDDEN_RESOURCE_CHARS }) return false
    return resourceId.split('/').none { it.isEmpty() || it == "." || it == ".." }
}

/** Strips control characters and caps length for untrusted peer display labels. */
internal fun sanitizePeerLabel(label: String, maxLength: Int = MAX_PEER_LABEL_LENGTH): String =
    label.filterNot { it.isISOControl() }.trim().take(maxLength)

/**
 * Fetches a cover from the phone's media proxy.
 *
 * Artwork travels as a resource rather than as bytes on the control channel, which reuses the whole
 * path the player already uses - `MediaProxyServer`'s own KDoc names this case: "a worst case is
 * video, audio, a caption track and artwork at once". The alternative would put a few hundred
 * kilobytes of Base64 through AES-GCM framing per track, against a 1 MiB frame limit, to avoid one
 * more HTTP request down a connection that is making thousands.
 *
 * **The pin is set on the connection, not inherited.** [ContentPlayer] installs one process-wide with
 * `HttpsURLConnection.setDefaultSSLSocketFactory`, because `DefaultHttpDataSource` takes its factory
 * from the static default - and relying on that here would be a bug that only appears sometimes: the
 * first snapshot can arrive before the player has been built, and this fetch would then validate a
 * self-signed ephemeral certificate against the platform's authorities and fail. So the factory is
 * built here and assigned to the connection. The session is needed for the host, the port and the
 * token anyway, so the fingerprint is already in hand.
 *
 * Every failure is null and a warning. A cover is enrichment: a session must not end because a JPEG
 * did not arrive, and the screen has a deliberate placeholder for exactly this.
 */
class ArtworkFetcher(private val session: ContentSession) {

    private val socketFactory = ProtocolBase64.decode(session.certificateFingerprint)
        ?.takeIf { it.size == FINGERPRINT_BYTES }
        ?.let {
            runCatching { EphemeralTls.client(it).socketFactory }
                .onFailure { e -> Log.status(TAG, "could not build pinned TLS factory for artwork", e) }
                .getOrNull()
        }

    /** Blocking. Call it off the main thread. */
    fun fetch(resourceId: String): Bitmap? {
        val factory = socketFactory ?: run {
            Log.status(TAG, "no usable certificate fingerprint, so no artwork will be fetched")
            return null
        }
        if (!isValidProxySession(session) || !isValidResourceId(resourceId)) {
            Log.status(TAG, "refusing invalid artwork proxy target")
            return null
        }
        val url = MediaProxy.url(session.host, session.port, session.token, resourceId)
        return try {
            val connection = URL(url).openConnection() as? HttpsURLConnection ?: return null
            connection.sslSocketFactory = factory
            connection.instanceFollowRedirects = false
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            try {
                if (connection.responseCode != HttpsURLConnection.HTTP_OK) {
                    Log.status(TAG, "the proxy answered ${connection.responseCode} for '$resourceId'")
                    return null
                }
                val bytes = readBounded(connection, resourceId) ?: return null
                decodeBounded(bytes)
            } finally {
                connection.disconnect()
            }
        } catch (e: IOException) {
            Log.status(TAG, "could not fetch artwork '$resourceId'", e)
            null
        } catch (e: SecurityException) {
            Log.status(TAG, "could not fetch artwork '$resourceId'", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "could not fetch artwork '$resourceId'", e)
            null
        }
    }

    /** Bounded read so a buggy or hostile peer cannot OOM the TV. */
    private fun readBounded(connection: HttpsURLConnection, resourceId: String): ByteArray? =
        connection.inputStream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(READ_CHUNK_BYTES)
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                if (out.size() + n > MAX_ARTWORK_BYTES) {
                    Log.status(TAG, "artwork '$resourceId' exceeds $MAX_ARTWORK_BYTES bytes; dropping it")
                    return null
                }
                out.write(chunk, 0, n)
            }
            out.toByteArray()
        }

    /** Decode with subsampling so a compressed decompression bomb cannot OOM the TV. */
    private fun decodeBounded(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        if (maxDim <= 0) return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        var sampleSize = 1
        while (maxDim / sampleSize > MAX_ARTWORK_DIMENSION) sampleSize *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private companion object {
        const val FINGERPRINT_BYTES = 32

        /** The phone is on the same LAN, and a cover is not worth waiting on as long as media is. */
        const val CONNECT_TIMEOUT_MS = 5_000
        const val READ_TIMEOUT_MS = 8_000
        const val READ_CHUNK_BYTES = 64 * 1024
        const val MAX_ARTWORK_BYTES = 4 * 1024 * 1024
        const val MAX_ARTWORK_DIMENSION = 2048
    }
}
