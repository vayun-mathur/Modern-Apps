package com.vayunmathur.securemail.network

import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.WebSocketClient
import com.vayunmathur.library.network.WsSession
import com.vayunmathur.library.network.webSocket
import com.vayunmathur.securemail.domain.mail.KeyLookupPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

// Wire framing: one opcode byte, then big-endian length fields.
private const val OP_BYTES = 1
private const val FLAGS_BYTES = 1
private const val LEN16_BYTES = 2
private const val LEN32_BYTES = 4
private const val BYTE_MASK = 0xFF
private const val SHIFT_8 = 8
private const val SHIFT_16 = 16
private const val SHIFT_24 = 24
private const val LAST_BYTE = 3
private const val MAX_U16 = 0xFFFF
private const val BACKOFF_INITIAL_MS = 1_000L
private const val BACKOFF_MAX_MS = 30_000L
private const val MAIL_SOCKET_TAG = "MailSocket"
private val SUB_CONTEXT = "maemail-sub-v1\u0000".toByteArray(Charsets.UTF_8)

/**
 * Live-socket mail relay (protocol v2), mirroring FindFamily's binary wire design:
 *
 * ```
 * server→client CHALLENGE : [0x08][32B nonce]
 * client→server SUB       : [0x01][u16 addrLen][address][u16 sigLen][detached sig][armored public key…]
 * server→client SUBRESP   : [0x09][status][u16 addrLen][address]
 * client→server PUB       : [0x02][flags][u16 fromLen][from][u16 rcptLen][recipient][raw PGP/MIME…]
 * client→server GETKEY    : [0x04][u16 addrLen][address UTF-8]
 * client→server FETCH     : [0x06][u16 idLen][message id UTF-8]
 * server→client MSG       : [0x03][flags][u32 idLen][id][u16 rcptLen][delivered-to][raw PGP/MIME…]
 * server→client KEYRESP   : [0x05][status][u16 addrLen][address UTF-8][armored public key…]
 * server→client FETCHED   : [0x07][u16 idLen][message id UTF-8][raw PGP/MIME…]
 * ```
 *
 * External WKD/VKS key lookups share the same `wss://mail.maemail.org/mail/ws`
 * connection as correlated JSON text frames:
 * ```
 * client→server WKD       : {"op":"wkd","id":"<corr-id>","email":"alice@example.org"}
 *                           {"op":"wkd","id":"<corr-id>","fingerprint":"0123..."}
 * server→client WKD_RESULT: {"op":"wkd_result","id":"<corr-id>","found":true,"key_b64":"<std b64>"}
 *                           {"op":"wkd_result","id":"<corr-id>","found":false}
 * ```
 *
 * flags bit0: 0 = encrypted PGP/MIME, 1 = unencrypted fallback (explicit opt-in only).
 * flags bit1: 0 = ham, 1 = spam (SPF/DKIM/DMARC failed at receipt; independent
 *   of PGP signing — unsigned mail is accepted, not spam).
 * KEYRESP status: 0 = none, 1 = found (key follows).
 * SUBRESP status: see [SUB_OK]…[SUB_INVALID].
 *
 * SUB authenticates one own address (primary or alias) by signing
 * `"maemail-sub-v1\0" || nonce || address` with that address's key; the first
 * SUB pins the key server-side. One socket SUBs every active identity, and the
 * server only accepts PUB from addresses this socket authenticated.
 */
object MailSocket {
    const val WS_URL = "wss://mail.maemail.org/mail/ws"

    const val OP_SUB: Byte = 0x01
    const val OP_PUB: Byte = 0x02
    const val OP_MSG: Byte = 0x03
    const val OP_GETKEY_REQ: Byte = 0x04
    const val OP_GETKEY_RESP: Byte = 0x05
    const val OP_FETCH_REQ: Byte = 0x06
    const val OP_FETCH_RESP: Byte = 0x07
    const val OP_CHALLENGE: Byte = 0x08
    const val OP_SUBRESP: Byte = 0x09

    const val FLAG_PLAIN: Byte = 0x01

    /** Spam flag: SPF/DKIM/DMARC verification failed at receipt (routes to Spam). */
    const val FLAG_SPAM: Byte = 0x02

    const val SUB_OK = 0
    const val SUB_TAKEN = 1
    const val SUB_BAD_SIG = 2
    const val SUB_RATE_LIMITED = 3
    const val SUB_INVALID = 4

    const val NONCE_LEN = 32

    /** Decoded MSG frame flags (bit0 = plaintext shape, bit1 = server spam verdict). */
    data class MsgFlags(
        val unencrypted: Boolean,
        val spam: Boolean,
    )

    /** One decoded MSG frame. [deliveredTo] is the own address it was routed to. */
    class InboundMsg(
        val id: String,
        val flags: MsgFlags,
        val deliveredTo: String,
        val raw: ByteArray,
    )

    const val KEY_NONE = 0
    const val KEY_FOUND = 1

    const val GETKEY_TIMEOUT_MS = 8_000L
    const val WKD_TIMEOUT_MS = 15_000L
    const val FETCH_TIMEOUT_MS = 15_000L
    const val SUB_TIMEOUT_MS = 10_000L
    const val CHALLENGE_TIMEOUT_MS = 10_000L
    const val PING_INTERVAL_MS = 30_000L
    const val LIVENESS_TIMEOUT_MS = 75_000L

    val json: Json = Json { ignoreUnknownKeys = true }

    /** In-flight key lookups keyed by lowercase address, completed on KEYRESP. */
    internal val pendingKeys = ConcurrentHashMap<String, CompletableDeferred<KeyResult?>>()

    /** In-flight external WKD/VKS lookups keyed by correlation id, completed on `wkd_result`. */
    internal val pendingWkd = ConcurrentHashMap<String, CompletableDeferred<ByteArray?>>()

    /** In-flight fetches keyed by message id, completed on FETCHED. */
    internal val pendingFetches = ConcurrentHashMap<String, CompletableDeferred<ByteArray?>>()

    /** In-flight [claim]s keyed by lowercase address, completed on SUBRESP. */
    internal val pendingSubs = ConcurrentHashMap<String, CompletableDeferred<Int>>()

    private val wkdSeq = AtomicLong(0L)

    /** This session's CHALLENGE nonce (null until received). */
    @Volatile private var nonce: ByteArray? = null

    @Volatile internal var session: WsSession? = null
        private set(value) {
            field = value
            _connected.value = value != null
        }
    private var loop: Job? = null

    private val _connected = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Live socket state for the UI to collect (replaces polling `connected`). */
    val connectedFlow: kotlinx.coroutines.flow.StateFlow<Boolean> = _connected

    val connected: Boolean get() = session != null

    /** Immutable value describing key result; carries address, armoredPublic. */
    data class KeyResult(
        val address: String,
        val armoredPublic: String?,
    )

    /** Immutable value describing identity snapshot; carries address, armoredPublic. */
    data class IdentitySnapshot(
        val address: String,
        val armoredPublic: String,
    )

    /**
     * Start (no-op if running) the persistent relay loop. On every (re)connect
     * each of [identities] is SUBbed with a challenge signature from [sign], so
     * registration self-heals; the socket stays up with zero identities so
     * onboarding can [claim]. [onMessage] receives each inbound MSG frame;
     * [onBump] fires on any inbound frame to refresh UI/sync state.
     * Broad catch keeps the reconnect loop alive across arbitrary transport/codec errors.
     */
    @Suppress("TooGenericExceptionCaught")
    @Synchronized
    fun start(
        scope: CoroutineScope,
        identities: suspend () -> List<IdentitySnapshot>,
        sign: suspend (address: String, payload: ByteArray) -> ByteArray?,
        onMessage: suspend (InboundMsg) -> Unit,
        onBump: () -> Unit = {},
    ) {
        if (loop?.isActive == true) return
        stop()
        loop =
            scope.launch(Dispatchers.IO) {
                val outer = this
                val myJob = currentCoroutineContext()[Job]
                var backoff = BACKOFF_INITIAL_MS
                while (isActive) {
                    val conn = CoroutineScope(Dispatchers.IO + Job(myJob))
                    try {
                        // mail.maemail.org is a pinned first-party host → platform trust is
                        // wrong here; the app inits NetworkClient with FIRST_PARTY.
                        webSocket(WS_URL) {
                            val ws = this
                            supervise(conn, outer, onMessage, onBump) { challenge ->
                                nonce = challenge
                                for (id in identities()) {
                                    val sig = sign(id.address, subPayload(challenge, id.address))
                                    if (sig == null) {
                                        Log.status(MAIL_SOCKET_TAG, "cannot sign SUB for ${id.address}")
                                        continue
                                    }
                                    send(subFrame(id.address, sig, id.armoredPublic))
                                }
                                // Publish only after the SUBs are on the wire: the server
                                // processes frames in order, so any PUB lands authenticated.
                                session = ws
                                backoff = BACKOFF_INITIAL_MS
                            }
                        }
                    } catch (e: CancellationException) {
                        conn.cancel()
                        synchronized(this@MailSocket) {
                            if (loop === myJob) clearSession()
                        }
                        throw e
                    } catch (e: Exception) {
                        Log.status(MAIL_SOCKET_TAG, "relay loop error", e)
                    }
                    conn.cancel()
                    synchronized(this@MailSocket) {
                        if (loop === myJob) clearSession()
                    }
                    if (!isActive) break
                    delay(backoff)
                    backoff = (backoff * 2).coerceAtMost(BACKOFF_MAX_MS)
                }
            }
    }

    @Synchronized
    fun stop() {
        loop?.cancel()
        loop = null
        clearSession()
    }

    private fun clearSession() {
        session = null
        nonce = null
        pendingKeys.values.forEach { it.complete(null) }
        pendingKeys.clear()
        pendingWkd.values.forEach { it.complete(null) }
        pendingWkd.clear()
        pendingFetches.values.forEach { it.complete(null) }
        pendingFetches.clear()
        pendingSubs.values.forEach { it.cancel() }
        pendingSubs.clear()
    }

    /**
     * Claims (or re-authenticates) [address] on the live session: signs this
     * session's challenge via [sign] and waits for SUBRESP. Returns the
     * [SUB_OK]…[SUB_INVALID] status, or null when offline / timed out.
     * Any failure (offline, timeout, signing) means the claim did not land: null, logged.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun claim(
        address: String,
        armoredPublic: String,
        sign: suspend (ByteArray) -> ByteArray,
    ): Int? {
        val s = session ?: return null
        val n = nonce ?: return null
        val key = address.lowercase()
        val created = CompletableDeferred<Int>()
        val existing = pendingSubs.putIfAbsent(key, created)
        val deferred = existing ?: created
        return try {
            if (existing == null) {
                s.send(subFrame(key, sign(subPayload(n, key)), armoredPublic))
            }
            withTimeoutOrNull(SUB_TIMEOUT_MS) { deferred.await() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(MAIL_SOCKET_TAG, "claim failed for $address", e)
            null
        } finally {
            if (existing == null) pendingSubs.remove(key, created)
        }
    }

    /** Publish an already-built PGP/MIME blob [from] an own address to [recipient]. False when offline. */
    @Suppress("TooGenericExceptionCaught")
    suspend fun publish(
        from: String,
        recipient: String,
        raw: ByteArray,
        unencrypted: Boolean = false,
    ): Boolean {
        val s = session
        if (s == null) {
            lastPublishError = "no session (relay offline)"
            return false
        }
        return try {
            s.send(pubFrame(from, recipient, raw, unencrypted))
            lastPublishError = null
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastPublishError = e.message?.takeIf { m -> m.isNotBlank() }
                ?: e.javaClass.simpleName ?: "socket write failed"
            Log.status(MAIL_SOCKET_TAG, "publish failed", e)
            false
        }
    }

    /**
     * Cause of the most recent [publish] failure (null after a success).
     * Read immediately after a `false` return — the next publish overwrites it.
     * Surfaced to the outbox `lastError` so retry shows the real cause instead
     * of one generic string.
     */
    @Volatile
    var lastPublishError: String? = null
        private set

    /**
     * Directory lookup over the socket (request/response with timeout).
     * Any failure (offline, timeout) means no key: null, logged.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun getKey(address: String): KeyResult? {
        val s = session ?: return null
        val key = address.lowercase()
        val created = CompletableDeferred<KeyResult?>()
        val existing = pendingKeys.putIfAbsent(key, created)
        val deferred = existing ?: created
        return try {
            if (existing == null) s.send(getKeyFrame(address))
            withTimeoutOrNull(GETKEY_TIMEOUT_MS) { deferred.await() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(MAIL_SOCKET_TAG, "getKey failed for $address", e)
            null
        } finally {
            if (existing == null) pendingKeys.remove(key, created)
        }
    }

    /**
     * Looks up an external recipient public key by email over the live relay
     * socket (`wkd` / `wkd_result` JSON RPC on `wss://mail.maemail.org/mail/ws`).
     * Returns canonical ASCII-armored public key text, or null on miss/offline/timeout.
     */
    suspend fun lookupWkdByEmail(email: String): String? {
        val normalized = KeyLookupPolicy.normalizeWkdEmail(email) ?: return null
        val s = session ?: return null
        return lookupWkd { id -> s.send(wkdEmailFrame(id, normalized)) }
    }

    /**
     * Looks up a public key by 40-hex OpenPGP fingerprint over the live relay
     * socket (`wkd` / `wkd_result` JSON RPC on `wss://mail.maemail.org/mail/ws`).
     * Returns canonical ASCII-armored public key text, or null on miss/offline/timeout.
     */
    suspend fun lookupWkdByFingerprint(fingerprint: String): String? {
        val normalized = KeyLookupPolicy.normalizeWkdFingerprint(fingerprint) ?: return null
        val s = session ?: return null
        return lookupWkd { id -> s.send(wkdFingerprintFrame(id, normalized)) }
    }

    internal suspend fun lookupWkd(
        timeoutMs: Long = WKD_TIMEOUT_MS,
        normalize: (ByteArray) -> String? = ::normalizeWkdKey,
        sendFrame: suspend (String) -> Unit,
    ): String? = awaitWkdLookup(pendingWkd, wkdSeq, timeoutMs, normalize, sendFrame)

    /**
     * Fetch one backlog message's blob by id (for missed fan-outs / fresh devices).
     * Any failure (offline, timeout) means no blob: null, logged.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun fetch(id: String): ByteArray? {
        val s = session ?: return null
        val created = CompletableDeferred<ByteArray?>()
        val existing = pendingFetches.putIfAbsent(id, created)
        val deferred = existing ?: created
        return try {
            if (existing == null) s.send(fetchFrame(id))
            withTimeoutOrNull(FETCH_TIMEOUT_MS) { deferred.await() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(MAIL_SOCKET_TAG, "fetch failed for $id", e)
            null
        } finally {
            if (existing == null) pendingFetches.remove(id, created)
        }
    }

    // ------------------------------------------------------------------
    // Session internals
    // ------------------------------------------------------------------

    private suspend fun WsSession.supervise(
        conn: CoroutineScope,
        outer: CoroutineScope,
        onMessage: suspend (InboundMsg) -> Unit,
        onBump: () -> Unit,
        onChallenge: suspend WsSession.(ByteArray) -> Unit,
    ) {
        val lastInbound = AtomicLong(System.currentTimeMillis())
        val challenge = CompletableDeferred<ByteArray>()
        val readerClosed = CompletableDeferred<Unit>()
        launchReader(conn, lastInbound, challenge, readerClosed, onMessage, onBump)
        try {
            val n = awaitChallenge(outer, challenge)
            if (n == null) {
                Log.status(MAIL_SOCKET_TAG, "no CHALLENGE from relay, reconnecting")
                return
            }
            onChallenge(n)
            keepAliveLoop(conn, outer, readerClosed, lastInbound)
        } finally {
            safeAbortSession(MAIL_SOCKET_TAG)
            conn.cancel()
        }
    }

    // Reader closes on any socket/frame error and signals the supervisor to reconnect.
    @Suppress("TooGenericExceptionCaught")
    private fun WsSession.launchReader(
        conn: CoroutineScope,
        lastInbound: AtomicLong,
        challenge: CompletableDeferred<ByteArray>,
        readerClosed: CompletableDeferred<Unit>,
        onMessage: suspend (InboundMsg) -> Unit,
        onBump: () -> Unit,
    ) {
        conn.launch {
            try {
                incoming.collect { frame ->
                    lastInbound.set(System.currentTimeMillis())
                    when (frame) {
                        is WebSocketClient.WsFrame.Binary -> {
                            val bytes = frame.bytes
                            if (bytes.firstOrNull() == OP_CHALLENGE && bytes.size == 1 + NONCE_LEN) {
                                challenge.complete(bytes.copyOfRange(1, bytes.size))
                            } else {
                                dispatch(bytes, onMessage)
                            }
                        }
                        is WebSocketClient.WsFrame.Text -> dispatchText(frame.text)
                        else -> Unit
                    }
                    runCatching { onBump() }.onFailure { e ->
                        if (e is CancellationException) throw e
                        Log.status(MAIL_SOCKET_TAG, "onBump callback failed", e)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(MAIL_SOCKET_TAG, "socket reader closed", e)
            } finally {
                readerClosed.complete(Unit)
                if (!challenge.isCompleted) challenge.cancel()
            }
        }
    }

    private suspend fun awaitChallenge(
        outer: CoroutineScope,
        challenge: CompletableDeferred<ByteArray>,
    ): ByteArray? =
        try {
            withTimeoutOrNull(CHALLENGE_TIMEOUT_MS) { challenge.await() }
        } catch (_: CancellationException) {
            if (!outer.isActive) throw CancellationException("relay stopped")
            null
        }

    private suspend fun WsSession.keepAliveLoop(
        conn: CoroutineScope,
        outer: CoroutineScope,
        readerClosed: CompletableDeferred<Unit>,
        lastInbound: AtomicLong,
    ) {
        var alive = true
        while (alive && outer.isActive && !readerClosed.isCompleted) {
            conn.launch { safePingSession(MAIL_SOCKET_TAG) }
            val closed = withTimeoutOrNull(PING_INTERVAL_MS) { readerClosed.await() } != null
            val stale = !closed && System.currentTimeMillis() - lastInbound.get() > LIVENESS_TIMEOUT_MS
            if (stale) Log.status(MAIL_SOCKET_TAG, "socket half-open, reconnecting")
            alive = !closed && !stale
        }
    }

    internal fun dispatchText(text: String) {
        val parsed = parseWkdResp(text) ?: return
        pendingWkd.remove(parsed.id)?.complete(parsed.keyBytes)
    }

    internal suspend fun dispatch(
        buf: ByteArray,
        onMessage: suspend (InboundMsg) -> Unit,
    ) {
        when (buf.firstOrNull()) {
            OP_MSG -> parseMsg(buf)?.let { onMessage(it) }
            OP_SUBRESP ->
                parseSubResp(buf)?.let { (addr, status) ->
                    val waiter = pendingSubs.remove(addr.lowercase())
                    if (waiter != null) {
                        waiter.complete(status)
                    } else if (status != SUB_OK) {
                        Log.status(MAIL_SOCKET_TAG, "relay rejected SUB for $addr (status $status)")
                    }
                }
            OP_GETKEY_RESP ->
                parseKeyResp(buf)?.let { (addr, key) ->
                    pendingKeys.remove(addr.lowercase())?.complete(KeyResult(addr, key))
                }
            OP_FETCH_RESP ->
                parseFetched(buf)?.let { (id, raw) ->
                    pendingFetches.remove(id)?.complete(raw)
                }
            else -> Unit
        }
    }

    // ------------------------------------------------------------------
    // Framing
    // ------------------------------------------------------------------

    /** The exact bytes a SUB signature covers (must match the server's `sub_payload`). */
    internal fun subPayload(
        nonce: ByteArray,
        address: String,
    ): ByteArray = SUB_CONTEXT + nonce + address.lowercase().toByteArray(Charsets.UTF_8)

    internal fun subFrame(
        address: String,
        signature: ByteArray,
        armoredPublic: String,
    ): ByteArray {
        val addr = address.lowercase().toByteArray(Charsets.UTF_8)
        val key = armoredPublic.toByteArray(Charsets.UTF_8)
        val out = ByteArray(OP_BYTES + LEN16_BYTES + addr.size + LEN16_BYTES + signature.size + key.size)
        out[0] = OP_SUB
        putU16(out, OP_BYTES, addr.size)
        addr.copyInto(out, OP_BYTES + LEN16_BYTES)
        putU16(out, OP_BYTES + LEN16_BYTES + addr.size, signature.size)
        signature.copyInto(out, OP_BYTES + LEN16_BYTES + LEN16_BYTES + addr.size)
        key.copyInto(out, OP_BYTES + LEN16_BYTES + LEN16_BYTES + addr.size + signature.size)
        return out
    }

    internal fun pubFrame(
        from: String,
        recipient: String,
        raw: ByteArray,
        unencrypted: Boolean,
    ): ByteArray {
        val sender = from.lowercase().toByteArray(Charsets.UTF_8)
        val rcpt = recipient.lowercase().toByteArray(Charsets.UTF_8)
        val out = ByteArray(OP_BYTES + FLAGS_BYTES + LEN16_BYTES + sender.size + LEN16_BYTES + rcpt.size + raw.size)
        out[0] = OP_PUB
        out[1] = if (unencrypted) FLAG_PLAIN else 0
        putU16(out, OP_BYTES + FLAGS_BYTES, sender.size)
        sender.copyInto(out, OP_BYTES + FLAGS_BYTES + LEN16_BYTES)
        putU16(out, OP_BYTES + FLAGS_BYTES + LEN16_BYTES + sender.size, rcpt.size)
        rcpt.copyInto(out, OP_BYTES + FLAGS_BYTES + LEN16_BYTES + LEN16_BYTES + sender.size)
        raw.copyInto(out, OP_BYTES + FLAGS_BYTES + LEN16_BYTES + LEN16_BYTES + sender.size + rcpt.size)
        return out
    }

    internal fun getKeyFrame(address: String): ByteArray {
        val addr = address.lowercase().toByteArray(Charsets.UTF_8)
        val out = ByteArray(OP_BYTES + LEN16_BYTES + addr.size)
        out[0] = OP_GETKEY_REQ
        putU16(out, OP_BYTES, addr.size)
        addr.copyInto(out, OP_BYTES + LEN16_BYTES)
        return out
    }

    internal fun fetchFrame(id: String): ByteArray {
        val raw = id.toByteArray(Charsets.UTF_8)
        val out = ByteArray(OP_BYTES + LEN16_BYTES + raw.size)
        out[0] = OP_FETCH_REQ
        putU16(out, 1, raw.size)
        raw.copyInto(out, OP_BYTES + LEN16_BYTES)
        return out
    }

    /** MSG: [0x03][flags][u32 idLen][id][u16 rcptLen][rcpt][raw…]. */
    internal fun parseMsg(buf: ByteArray): InboundMsg? {
        val minOverhead = OP_BYTES + FLAGS_BYTES + LEN32_BYTES + LEN16_BYTES
        if (buf.size < minOverhead) return null
        val flags = buf[OP_BYTES].toInt() and BYTE_MASK
        val parsed =
            MsgFlags(
                unencrypted = (flags and FLAG_PLAIN.toInt()) != 0,
                spam = (flags and FLAG_SPAM.toInt()) != 0,
            )
        val idLen = readU32(buf, OP_BYTES + FLAGS_BYTES)
        if (idLen < 0 || idLen > buf.size - minOverhead) return null
        val idStart = OP_BYTES + FLAGS_BYTES + LEN32_BYTES
        val id = buf.copyOfRange(idStart, idStart + idLen).toString(Charsets.UTF_8)
        val rcptOff = idStart + idLen
        val rcptLen = readU16(buf, rcptOff)
        if (rcptLen > buf.size - (rcptOff + LEN16_BYTES)) return null
        val rcpt = buf.copyOfRange(rcptOff + LEN16_BYTES, rcptOff + LEN16_BYTES + rcptLen).toString(Charsets.UTF_8)
        val raw = buf.copyOfRange(rcptOff + LEN16_BYTES + rcptLen, buf.size)
        return InboundMsg(id, parsed, rcpt, raw)
    }

    /** SUBRESP: [0x09][status][u16 addrLen][address] → (address, status). */
    internal fun parseSubResp(buf: ByteArray): Pair<String, Int>? {
        val header = OP_BYTES + FLAGS_BYTES + LEN16_BYTES
        if (buf.size < header) return null
        val status = buf[OP_BYTES].toInt() and BYTE_MASK
        val addrLen = readU16(buf, OP_BYTES + FLAGS_BYTES)
        if (addrLen > buf.size - header) return null
        return buf.copyOfRange(header, header + addrLen).toString(Charsets.UTF_8) to status
    }

    /** KEYRESP: [0x05][status][u16 addrLen][address][key…] → (address, key?). */
    internal fun parseKeyResp(buf: ByteArray): Pair<String, String?>? {
        val header = OP_BYTES + FLAGS_BYTES + LEN16_BYTES
        if (buf.size < header) return null
        val status = buf[OP_BYTES].toInt() and BYTE_MASK
        val addrLen = readU16(buf, OP_BYTES + FLAGS_BYTES)
        if (addrLen > buf.size - header) return null
        val addr = buf.copyOfRange(header, header + addrLen).toString(Charsets.UTF_8)
        val key =
            if (status == KEY_FOUND && buf.size > header + addrLen) {
                buf.copyOfRange(header + addrLen, buf.size).toString(Charsets.UTF_8)
            } else {
                null
            }
        return addr to key
    }

    /** FETCHED: [0x07][u16 idLen][id][raw…] → (id, raw). */
    internal fun parseFetched(buf: ByteArray): Pair<String, ByteArray>? {
        val header = OP_BYTES + LEN16_BYTES
        if (buf.size < header) return null
        val idLen = readU16(buf, OP_BYTES)
        if (idLen > buf.size - header) return null
        val id = buf.copyOfRange(header, header + idLen).toString(Charsets.UTF_8)
        return id to buf.copyOfRange(header + idLen, buf.size)
    }

    internal fun putU16(
        dst: ByteArray,
        off: Int,
        v: Int,
    ) {
        require(v in 0..MAX_U16) { "u16 out of range: $v" }
        dst[off] = (v shr SHIFT_8).toByte()
        dst[off + 1] = v.toByte()
    }

    internal fun readU16(
        src: ByteArray,
        off: Int,
    ): Int = ((src[off].toInt() and BYTE_MASK) shl SHIFT_8) or (src[off + 1].toInt() and BYTE_MASK)

    internal fun readU32(
        src: ByteArray,
        off: Int,
    ): Int =
        ((src[off].toInt() and BYTE_MASK) shl SHIFT_24) or
            ((src[off + 1].toInt() and BYTE_MASK) shl SHIFT_16) or
            ((src[off + 2].toInt() and BYTE_MASK) shl SHIFT_8) or
            (src[off + LAST_BYTE].toInt() and BYTE_MASK)
}

/** Federation DTOs shared with the server's /mail/v1 HTTP surface (Phase 2 SMTP). */
@Serializable
data class FederatedSendRequest(
    val from: String,
    val toExternal: List<String>,
    /** Armored PGP/MIME for key-known externals; null entries send clear. */
    val armoredBodies: List<String?>,
    val subject: String,
)

// Ping failure is non-fatal; liveness timeout handles dead sockets.
@Suppress("TooGenericExceptionCaught")
private suspend fun WsSession.safePingSession(tag: String) {
    try {
        ping()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.status(tag, "relay ping failed", e)
    }
}

// Best-effort socket teardown during reconnect/close.
@Suppress("TooGenericExceptionCaught")
private suspend fun WsSession.safeAbortSession(tag: String) {
    try {
        abort()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.status(tag, "relay abort failed", e)
    }
}
