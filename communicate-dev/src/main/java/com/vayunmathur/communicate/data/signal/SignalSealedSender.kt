package com.vayunmathur.communicate.data.signal

import com.vayunmathur.communicate.service.SignalCryptoClient
import com.vayunmathur.communicate.service.parseSenderCertificate
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLSocketFactory
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Sealed sender support: the delivery certificate that proves who we are to the *recipient* without
 * telling the server, and the unidentified-access key that authorises an unauthenticated send.
 *
 * Certificate parsing runs in-process via pure-Rust `communicate_signal_pq` through
 * [SignalCryptoClient] and returns a pure-Kotlin [ParsedSenderCertificate].
 */
@OptIn(ExperimentalEncodingApi::class)
object SignalSealedSender {
    private const val TAG = "SignalSealedSender"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private const val BLOCK_BYTES = 16
    private const val BASE64_QUAD = 4
    private const val BASE64_SINGLE_PAD = 3

    /** Refresh this far ahead of expiry so a send never races the rotation. */
    private const val EXPIRY_BUFFER_MS = 24 * 60 * 60 * 1000L

    /** The header that carries the access key on an unauthenticated send. */
    const val ACCESS_KEY_HEADER = "Unidentified-Access-Key"

    private val json = Json { ignoreUnknownKeys = true }

    /** Pure-Kotlin parsed sealed-sender delivery certificate (no native handles). */
    data class ParsedSenderCertificate(
        val serialized: ByteArray,
        val expiration: Long,
        val includesE164: Boolean,
    )

    /**
     * The cached certificate, refetched when absent or within [EXPIRY_BUFFER_MS] of expiry. Returns
     * null when it cannot be obtained, which means "send identified instead".
     */
    suspend fun senderCertificate(
        db: SignalDatabase,
        authHeader: String,
        sslSocketFactory: SSLSocketFactory?,
        includeE164: Boolean = false,
    ): ParsedSenderCertificate? {
        val cached = try { db.senderCertificateDao().get() } catch (_: Exception) { null }
        val now = System.currentTimeMillis()
        if (cached != null && cached.includesE164 == includeE164 && cached.expiration - EXPIRY_BUFFER_MS > now) {
            val parsed = try {
                val p = SignalCryptoClient.parseSenderCertificate(cached.record)
                ParsedSenderCertificate(p.serialized, p.expiration, p.includesE164)
            } catch (_: Throwable) {
                null
            }
            if (parsed != null) return parsed
        }

        val fetched = fetchCertificate(authHeader, sslSocketFactory, includeE164) ?: return null
        try {
            db.senderCertificateDao().upsert(
                SignalSenderCertificate(
                    record = fetched.serialized,
                    expiration = fetched.expiration,
                    includesE164 = fetched.includesE164,
                ),
            )
        } catch (expected: Throwable) {
            Log.status(TAG, "could not cache the sender certificate", expected)
        }
        return fetched
    }

    private suspend fun fetchCertificate(
        authHeader: String,
        sslSocketFactory: SSLSocketFactory?,
        includeE164: Boolean,
    ): ParsedSenderCertificate? {
        val path = if (includeE164) "/v1/certificate/delivery" else "/v1/certificate/delivery?includeE164=false"
        val resp = try {
            NetworkClient.execute(
                "https://chat.signal.org$path",
                method = "GET",
                headers = mapOf("Authorization" to "Basic $authHeader"),
                sslSocketFactory = sslSocketFactory,
            )
        } catch (expected: Throwable) {
            Log.status(TAG, "delivery certificate fetch failed", expected)
            return null
        }
        if (!resp.isSuccess) {
            Log.status(TAG, "delivery certificate fetch failed: ${resp.status} ${resp.statusMessage}")
            return null
        }
        return parseCertificate(resp.text)
    }

    /** Response is `{"certificate":"<base64>"}`. [warn] is injectable so this stays testable off-device. */
    internal fun parseCertificate(
        body: String,
        warn: (String) -> Unit = { Log.status(TAG, it) },
    ): ParsedSenderCertificate? {
        val encoded = try {
            json.parseToJsonElement(body).jsonObject["certificate"]?.jsonPrimitive?.content
        } catch (_: Exception) {
            null
        }
        if (encoded.isNullOrEmpty()) {
            warn("delivery certificate response had no certificate field")
            return null
        }
        return try {
            val parsed = SignalCryptoClient.parseSenderCertificate(decodeBase64(encoded))
            ParsedSenderCertificate(parsed.serialized, parsed.expiration, parsed.includesE164)
        } catch (expected: Throwable) {
            warn("delivery certificate did not parse: ${expected.message}")
            null
        }
    }

    /**
     * The recipient's unidentified-access key, or null when we do not hold their profile key and so
     * must send identified.
     */
    suspend fun accessKeyFor(db: SignalDatabase, aci: String): ByteArray? {
        val stored = try { db.profileKeyDao().get(aci) } catch (_: Exception) { null } ?: return null
        return deriveAccessKey(stored.profileKey)
    }

    /** Remember a profile key learned from an inbound message. */
    suspend fun rememberProfileKey(db: SignalDatabase, aci: String, profileKey: ByteArray) {
        if (profileKey.size != PROFILE_KEY_SIZE) {
            Log.status(TAG, "ignoring a ${profileKey.size}-byte profile key for $aci")
            return
        }
        try {
            db.profileKeyDao().upsert(SignalProfileKey(address = aci, profileKey = profileKey))
        } catch (expected: Throwable) {
            Log.status(TAG, "could not store the profile key for $aci", expected)
        }
    }

    private const val PROFILE_KEY_SIZE = 32

    /**
     * AES-256-GCM of 16 zero bytes under the profile key with a 12-byte zero nonce, truncated to the
     * first 16 bytes. Deliberately not an HKDF — this matches the official derivation exactly.
     */
    fun deriveAccessKey(profileKey: ByteArray): ByteArray? {
        if (profileKey.size != PROFILE_KEY_SIZE) return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(profileKey, "AES"),
                GCMParameterSpec(GCM_TAG_BITS, ByteArray(GCM_IV_BYTES)),
            )
            cipher.doFinal(ByteArray(BLOCK_BYTES)).copyOf(BLOCK_BYTES)
        } catch (expected: Throwable) {
            Log.status(TAG, "access key derivation failed", expected)
            null
        }
    }

    fun accessKeyHeader(accessKey: ByteArray): String =
        "$ACCESS_KEY_HEADER:${Base64.Default.encode(accessKey)}"

    private fun decodeBase64(value: String): ByteArray {
        val padded = when (value.length % BASE64_QUAD) {
            2 -> "$value=="
            BASE64_SINGLE_PAD -> "$value="
            else -> value
        }
        return Base64.Default.decode(padded)
    }
}
