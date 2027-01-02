package com.vayunmathur.securemail.network

import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

private const val WKD_LOG_TAG = "MailSocket"
internal const val OP_WKD = "wkd"
internal const val OP_WKD_RESULT = "wkd_result"

@Serializable
internal data class WkdRequest(
    val op: String,
    val id: String,
    val email: String? = null,
    val fingerprint: String? = null,
)

@Serializable
internal data class WkdResponse(
    val op: String = "",
    val id: String = "",
    val found: Boolean = false,
    @SerialName("key_b64")
    val keyB64: String? = null,
)

internal class WkdResult(
    val id: String,
    val found: Boolean,
    val keyBytes: ByteArray?,
)

internal fun wkdEmailFrame(
    id: String,
    email: String,
): String = MailSocket.json.encodeToString(WkdRequest.serializer(), WkdRequest(op = OP_WKD, id = id, email = email))

internal fun wkdFingerprintFrame(
    id: String,
    fingerprint: String,
): String =
    MailSocket.json.encodeToString(
        WkdRequest.serializer(),
        WkdRequest(op = OP_WKD, id = id, fingerprint = fingerprint),
    )

// Pure parser (no Android Log calls, matching parseMsg/parseKeyResp): malformed or unrelated
// text frames return null; malformed key_b64 resolves as not-found so callers unblock immediately.
@Suppress("TooGenericExceptionCaught")
internal fun parseWkdResp(text: String): WkdResult? {
    val resp =
        try {
            MailSocket.json.decodeFromString(WkdResponse.serializer(), text)
        } catch (_: Exception) {
            return null
        }
    if (resp.op != OP_WKD_RESULT || resp.id.isBlank()) return null
    if (!resp.found) return WkdResult(resp.id, found = false, keyBytes = null)
    val b64 = resp.keyB64?.trim()
    if (b64.isNullOrEmpty()) return WkdResult(resp.id, found = false, keyBytes = null)
    val raw =
        try {
            Base64.getDecoder().decode(b64)
        } catch (_: IllegalArgumentException) {
            return WkdResult(resp.id, found = false, keyBytes = null)
        }
    if (raw.isEmpty()) return WkdResult(resp.id, found = false, keyBytes = null)
    return WkdResult(resp.id, found = true, keyBytes = raw)
}

internal fun normalizeWkdKey(raw: ByteArray): String? =
    runCatching {
        com.vayunmathur.e2ee.Pgp
            .normalizeKey(raw)
    }.onFailure { e -> Log.status(WKD_LOG_TAG, "WKD key normalization failed", e) }
        .getOrNull()

// Any socket/timeout/decode failure degrades to no key (null, logged); cancellation propagates cleanly.
@Suppress("TooGenericExceptionCaught")
internal suspend fun awaitWkdLookup(
    pending: ConcurrentHashMap<String, CompletableDeferred<ByteArray?>>,
    seq: AtomicLong,
    timeoutMs: Long,
    normalize: (ByteArray) -> String?,
    sendFrame: suspend (String) -> Unit,
): String? {
    val id = "wkd-${seq.incrementAndGet()}"
    val deferred = CompletableDeferred<ByteArray?>()
    pending[id] = deferred
    val raw =
        try {
            sendFrame(id)
            withTimeoutOrNull(timeoutMs) { deferred.await() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(WKD_LOG_TAG, "wkd lookup failed for $id", e)
            null
        } finally {
            pending.remove(id, deferred)
        }
    if (raw == null || raw.isEmpty()) return null
    return normalize(raw)
}
