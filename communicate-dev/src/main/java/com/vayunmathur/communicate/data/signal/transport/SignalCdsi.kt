package com.vayunmathur.communicate.data.signal.transport

import com.vayunmathur.communicate.service.CdsiInvalidTokenException
import com.vayunmathur.communicate.service.SignalCryptoClient
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.WebSocketClient
import com.vayunmathur.library.network.webSocket
import java.io.IOException
import javax.net.ssl.SSLSocketFactory
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Contact discovery (CDSI), which is the only way to learn the ACI behind a phone number — Signal
 * addresses messages by ACI, and modern envelopes carry no E164, so without this a number from the
 * address book cannot be messaged at all.
 *
 * Transport runs over `:library:network`'s WebSocket stack (`wss://cdsi.signal.org/v1/{mrenclave}/discovery`)
 * with pure-Rust SGX DCAP attestation and post-quantum Noise encryption via [SignalCryptoClient].
 */
@OptIn(ExperimentalEncodingApi::class)
object SignalCdsi {
    /** Test seam: localhost base replacing the fixed chat host. */
    internal var chatBaseForTest: String? = null

    /** Test seam: localhost WebSocket base replacing `wss://cdsi.signal.org`. */
    internal var cdsiWsBaseForTest: String? = null

    private const val TAG = "SignalCdsi"
    private const val CDSI_WS_BASE = "wss://cdsi.signal.org"
    private const val LIBSIGNAL_COMPAT_VERSION = "0.101.2"
    private const val WS_CLOSE_NORMAL = 1000
    private const val WS_CLOSE_INVALID_TOKEN = 4101
    private const val MS_PER_SECOND = 1000L

    private val json = Json { ignoreUnknownKeys = true }

    /** Short-lived CDSi credentials (username/password) for one contact-discovery lookup. */
    data class Credentials(val username: String, val password: String)

    /** One discovered account. [aci] is null when the number is registered but its ACI is withheld. */
    data class Discovered(val e164: String, val aci: String?, val pni: String?)

    /** The result of a CDSi lookup: discovered accounts plus a rate-limit continuation token. */
    data class LookupResult(
        val discovered: List<Discovered>,
        /** Continuation token to reuse next time, reducing rate-limit cost. */
        val token: ByteArray?,
    )

    /** Enclave credentials from `GET /v2/directory/auth`, distinct from the account's own auth. */
    suspend fun fetchCredentials(authHeader: String, sslSocketFactory: SSLSocketFactory?): Credentials? {
        val resp = try {
            NetworkClient.execute(
                "${chatBaseForTest ?: "https://chat.signal.org"}/v2/directory/auth",
                method = "GET",
                headers = mapOf("Authorization" to "Basic $authHeader"),
                sslSocketFactory = sslSocketFactory,
            )
        } catch (expected: Throwable) {
            Log.status(TAG, "CDSI auth fetch failed", expected)
            return null
        }
        if (!resp.isSuccess) {
            Log.status(TAG, "CDSI auth fetch failed: ${resp.status} ${resp.statusMessage}")
            return null
        }
        return parseCredentials(resp.text)
    }

    internal fun parseCredentials(body: String, warn: (String) -> Unit = { Log.status(TAG, it) }): Credentials? {
        val root = try {
            json.parseToJsonElement(body).jsonObject
        } catch (expected: Exception) {
            warn("unparseable CDSI auth response: ${expected.message}")
            return null
        }
        val username = try { root["username"]?.jsonPrimitive?.content } catch (_: Exception) { null }
        val password = try { root["password"]?.jsonPrimitive?.content } catch (_: Exception) { null }
        if (username.isNullOrEmpty() || password.isNullOrEmpty()) {
            warn("CDSI auth response was missing username or password")
            return null
        }
        return Credentials(username, password)
    }

    /**
     * Look up [newE164s] (and re-assert [previousE164s]) against the enclave.
     *
     * [previousE164s] plus [token] is the incremental form, which costs less quota. The token must match
     * the set it was issued for, so a mismatch is retried as a full lookup rather than failing.
     */
    suspend fun lookup(
        credentials: Credentials,
        previousE164s: Set<String>,
        newE164s: Set<String>,
        token: ByteArray?,
    ): LookupResult? {
        if (previousE164s.isEmpty() && newE164s.isEmpty()) return LookupResult(emptyList(), token)
        return try {
            performLookup(credentials, previousE164s, newE164s, token)
        } catch (expected1: Throwable) {
            val cause =
                if (expected1 is java.util.concurrent.ExecutionException) expected1.cause ?: expected1 else expected1
            if (cause is CdsiInvalidTokenException && token != null) {
                Log.status(TAG, "CDSI token no longer valid, retrying as a full lookup")
                try {
                    performLookup(credentials, emptySet(), previousE164s + newE164s, null)
                } catch (expected: Throwable) {
                    Log.status(TAG, "CDSI lookup failed", expected)
                    null
                }
            } else {
                Log.status(TAG, "CDSI lookup failed", cause)
                null
            }
        }
    }

    private suspend fun performLookup(
        credentials: Credentials,
        previousE164s: Set<String>,
        newE164s: Set<String>,
        token: ByteArray?,
    ): LookupResult {
        val mrenclaveHex = SignalCryptoClient.cdsiEnclaveIdProdHex()
        val url = "${cdsiWsBaseForTest ?: CDSI_WS_BASE}/v1/$mrenclaveHex/discovery"
        val basicAuth = Base64.Default.encode(
            "${credentials.username}:${credentials.password}".toByteArray(Charsets.UTF_8),
        )
        val headers = mapOf(
            "Authorization" to "Basic $basicAuth",
            "User-Agent" to "${SignalPayload.userAgent()} libsignal/$LIBSIGNAL_COMPAT_VERSION",
        )
        var result: LookupResult? = null
        webSocket(url = url, headers = headers) {
            result = runSession(previousE164s, newE164s, token)
        }
        return result ?: throw IOException("CDSI lookup produced no result")
    }

    private suspend fun com.vayunmathur.library.network.WsSession.runSession(
        previousE164s: Set<String>,
        newE164s: Set<String>,
        token: ByteArray?,
    ): LookupResult = coroutineScope {
        val frames = Channel<WebSocketClient.WsFrame>(Channel.UNLIMITED)
        val reader = launch {
            try {
                incoming.collect { frames.send(it) }
            } finally {
                frames.close()
            }
        }
        var handle = 0L
        try {
            val attestationMsg = nextBinaryRequired(frames)
            val nowSecs = System.currentTimeMillis() / MS_PER_SECOND
            val (sessionHandle, initialReq) = SignalCryptoClient.cdsiHandshakeStart(attestationMsg, nowSecs)
            handle = sessionHandle
            send(initialReq)

            val serverHsResp = nextBinaryRequired(frames)
            SignalCryptoClient.cdsiHandshakeFinish(handle, serverHsResp)

            val encReq = SignalCryptoClient.cdsiEncryptRequest(handle, previousE164s, newE164s, token)
            send(encReq)

            val tokenFrame = nextBinaryRequired(frames)
            val tokenPlain = SignalCryptoClient.cdsiDecryptResponse(handle, tokenFrame)
            val issuedToken = SignalCryptoClient.cdsiParseResponses(listOf(tokenPlain)).token
            if (issuedToken.isEmpty()) throw IOException("CDSI response missing continuation token")

            send(SignalCryptoClient.cdsiEncryptTokenAck(handle))

            val decryptedChunks = mutableListOf<ByteArray>()
            while (true) {
                val chunk = nextBinaryOrNormalClose(frames) ?: break
                decryptedChunks += SignalCryptoClient.cdsiDecryptResponse(handle, chunk)
            }
            if (decryptedChunks.isEmpty()) throw IOException("CDSI closed before sending lookup entries")

            val parsed = SignalCryptoClient.cdsiParseResponses(decryptedChunks)
            val discovered = parsed.entries.map { entry ->
                Discovered(e164 = entry.e164, aci = entry.aci, pni = entry.pni)
            }
            Log.status(TAG, "CDSI returned ${discovered.size} entries (permits used ${parsed.debugPermitsUsed})")
            LookupResult(discovered, if (issuedToken.isNotEmpty()) issuedToken else token)
        } finally {
            reader.cancel()
            if (handle != 0L) SignalCryptoClient.cdsiClose(handle)
        }
    }

    private suspend fun nextBinaryRequired(frames: Channel<WebSocketClient.WsFrame>): ByteArray =
        nextBinaryOrNormalClose(frames) ?: throw IOException("CDSI WebSocket closed unexpectedly")

    private suspend fun nextBinaryOrNormalClose(frames: Channel<WebSocketClient.WsFrame>): ByteArray? {
        while (true) {
            val frame = frames.receiveCatching().getOrNull() ?: return null
            when (frame) {
                is WebSocketClient.WsFrame.Binary -> return frame.bytes
                is WebSocketClient.WsFrame.Close -> {
                    if (frame.code == WS_CLOSE_NORMAL) return null
                    if (frame.code == WS_CLOSE_INVALID_TOKEN) {
                        throw CdsiInvalidTokenException(frame.reason.ifEmpty { "CDSI invalid token" })
                    }
                    throw IOException("CDSI WebSocket closed with code ${frame.code}: ${frame.reason}")
                }
                is WebSocketClient.WsFrame.Ping, is WebSocketClient.WsFrame.Pong -> continue
                is WebSocketClient.WsFrame.Text -> throw IOException("unexpected text frame from CDSI")
            }
        }
    }
}
