@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.office.sync

import android.content.Context
import com.vayunmathur.e2ee.E2ee
import com.vayunmathur.e2ee.E2eeKeyStore
import com.vayunmathur.e2ee.Pqc
import com.vayunmathur.e2ee.PqcIdentity
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.uuid.Uuid

/**
 * Singleton holding office sync state and operations over `wss://api.maproj.org/office/ws`.
 *
 * Every relay interaction — `register`, `getkey`, `append`, `pull`, plus live `sub`,
 * `append`, and ephemeral `presence` — rides the app's WebSocket exclusively (no HTTP).
 */
object OfficeSync {
    // Cloudflare-fronted; covered by the FIRST_PARTY pins.
    private const val WS_URL = "wss://api.maproj.org/office/ws"
    private const val TAG = "OfficeSync"
    private const val STATUS_OK = 200
    private val STATUS_SUCCESS = 200..299
    private const val STATUS_CONFLICT = 409
    private const val MAX_CAS_RETRIES = 3

    internal val json = Json { ignoreUnknownKeys = true }
    private val relay = OfficeRelaySocket(WS_URL, TAG, json)

    internal lateinit var identity: PqcIdentity
    var deviceId: String = ""
        private set
    private var initialized = false
    private val initMutex = Mutex()

    /** WebSocket transport seam: null uses `webSocket`; tests install a fake. */
    internal var wsTransport: OfficeWsTransport?
        get() = relay.transport
        set(value) {
            relay.transport = value
        }

    /** Per-RPC timeout; tests can tighten this to verify timeout behavior quickly. */
    internal var rpcTimeoutMs: Long
        get() = relay.rpcTimeoutMs
        set(value) {
            relay.rpcTimeoutMs = value
        }

    internal fun resetForTest() {
        stopLive()
        initialized = false
        relay.rpcTimeoutMs = OfficeRelaySocket.DEFAULT_RPC_TIMEOUT_MS
    }

    private class DataStoreKeyStore(private val ds: DataStoreUtils) : E2eeKeyStore {
        override suspend fun getBytes(name: String): ByteArray? = ds.getByteArrayAwait(name)
        override suspend fun setBytes(name: String, value: ByteArray, onlyIfAbsent: Boolean) =
            ds.setByteArray(name, value, onlyIfAbsent)
    }

    suspend fun init(context: Context): Boolean {
        if (initialized) return true
        return initMutex.withLock {
            if (initialized) return@withLock true
            val ds = DataStoreUtils.getInstance(context)
            identity = PqcIdentity.loadOrCreate(DataStoreKeyStore(ds), "office")
            // Use suspend hydration variant to avoid cold-start empty race.
            var id = ds.getStringAwait("officeDeviceId")
            if (id == null) {
                id = Uuid.random().toString()
                ds.setString("officeDeviceId", id, true)
            }
            deviceId = ds.getStringAwait("officeDeviceId") ?: id
            val registered = register()
            if (registered) initialized = true
            registered
        }
    }

    internal suspend fun register(
        id: String = deviceId,
        bundle: ByteArray = identity.publicBundle,
    ): Boolean {
        val reqId = relay.nextReqId()
        val payload = json.encodeToString(
            RegisterRpcReq(op = "register", reqId = reqId, id = id, bundle = Base64.encode(bundle)),
        )
        val resp = relay.callRpc(reqId, payload) ?: return false
        return resp.ok && resp.status in STATUS_SUCCESS
    }

    suspend fun getKey(id: String): ByteArray? {
        val reqId = relay.nextReqId()
        val payload = json.encodeToString(GetKeyRpcReq(op = "getkey", reqId = reqId, id = id))
        val resp = relay.callRpc(reqId, payload) ?: return null
        if (!resp.ok || resp.status != STATUS_OK) return null
        val bundleB64 = resp.bundle ?: return null
        // Relay stores registrations verbatim; a malformed bundle must not crash the caller.
        return runCatching { Base64.decode(bundleB64) }.getOrNull()
    }

    fun newDocumentKey(): ByteArray = E2ee.newContentKey()
    fun newDocumentId(): String = Uuid.random().toString()

    suspend fun appendDocActions(docId: String, key: ByteArray, items: List<String>): Int? {
        val blobs = items.map { Base64.encode(E2ee.aesEncrypt(key, it.encodeToByteArray())) }
        return append(docId, blobs)
    }

    /**
     * Pulls doc actions since [since], or returns null on transport/relay
     * failure. Null is deliberately distinct from an empty success: callers
     * must not advance their cursor, persist-as-synced, or treat "no news"
     * as confirmed when the relay never answered. Individual undecryptable
     * items in a successful batch are still skipped (one bad blob must not
     * drop the batch).
     */
    suspend fun pullDocActions(docId: String, key: ByteArray, since: Int): DocActionsResult? {
        val p = pull(docId, since) ?: return null
        val items = p.actions.mapNotNull { b ->
            runCatching { E2ee.aesDecrypt(key, Base64.decode(b)).decodeToString() }
                .getOrNull()
        }
        return DocActionsResult(items, p.seq)
    }

    suspend fun sendInvite(
        recipientId: String,
        docId: String,
        key: ByteArray,
        title: String,
        charMode: Boolean,
        role: String,
        ownerKeyB64: String,
        charKind: String,
    ): Boolean {
        val peerBundle = getKey(recipientId) ?: return false
        val invite = json.encodeToString(
            Invite(docId, Base64.encode(key), title, charMode, role, ownerKeyB64, charKind),
        )
        val blob = Base64.encode(Pqc.encryptTo(peerBundle, invite.encodeToByteArray()))
        return append("inbox:$recipientId", listOf(blob)) != null
    }

    /**
     * Sends a PQC-sealed join request to a document owner's inbox. Carries only public
     * ids (never the content key); the owner approves with one tap, which triggers the
     * existing seal-to-recipient [sendInvite]. Rides the same `inbox:<ownerId>` channel
     * as invites — distinguished by the `kind:"req"` discriminator (see [pullInbox]).
     */
    suspend fun sendJoinRequest(ownerId: String, docId: String, requesterId: String, name: String): Boolean {
        val ownerBundle = getKey(ownerId) ?: return false
        val req = json.encodeToString(JoinRequest(docId = docId, requesterId = requesterId, name = name))
        val blob = Base64.encode(Pqc.encryptTo(ownerBundle, req.encodeToByteArray()))
        return append("inbox:$ownerId", listOf(blob)) != null
    }

    suspend fun pullInvites(since: Int): InvitesResult {
        val inbox = pullInbox(since)
        return InvitesResult(inbox.invites, inbox.seq)
    }

    /**
     * Tolerant inbox reader: decrypts each blob and sorts it into invites (default kind,
     * for backward compatibility with existing installs) vs join requests (`kind:"req"`).
     * Unparseable/foreign blobs are skipped so one bad item never drops the batch.
     */
    suspend fun pullInbox(since: Int): InboxResult {
        val p = pull("inbox:$deviceId", since) ?: return InboxResult(emptyList(), emptyList(), since)
        val plain = p.actions.mapNotNull { b ->
            runCatching { identity.decrypt(Base64.decode(b)) }.getOrNull()?.decodeToString()
        }
        val (invites, requests) = sortInboxText(plain)
        return InboxResult(invites, requests, p.seq)
    }

    /**
     * Sorts decrypted inbox blobs into invites vs join requests. The `kind:"req"`
     * marker distinguishes them, but the shared [json] omits defaulted fields on
     * encode — so a JoinRequest arrives WITHOUT its kind marker. Blobs that fail
     * Invite decoding therefore fall back to JoinRequest decoding instead of
     * being silently dropped (previously every join request was lost here).
     */
    internal fun sortInboxText(items: List<String>): Pair<List<Invite>, List<JoinRequest>> {
        val invites = mutableListOf<Invite>()
        val requests = mutableListOf<JoinRequest>()
        for (text in items) {
            val kind = runCatching { json.decodeFromString<InboxEnvelope>(text).kind }.getOrNull().orEmpty()
            if (kind == "req") {
                runCatching { json.decodeFromString<JoinRequest>(text) }.getOrNull()?.let { requests.add(it) }
            } else {
                runCatching { json.decodeFromString<Invite>(text) }.getOrNull()?.let { invites.add(it) }
                    ?: runCatching { json.decodeFromString<JoinRequest>(text) }.getOrNull()?.let {
                        requests.add(it)
                    }
            }
        }
        return invites to requests
    }

    val publicBundle: ByteArray get() = identity.publicBundle

    // --- Live sync + presence over WebSocket (Android-only WebSocketClient) ---

    fun startLive(
        scope: CoroutineScope,
        channel: String,
        onConnected: suspend () -> Unit,
        onMessage: (String) -> Unit,
    ) {
        relay.startLive(
            scope = scope,
            channel = channel,
            subFrame = json.encodeToString(SubMsg("sub", channel)),
            onConnected = onConnected,
            onMessage = onMessage,
        )
    }

    fun stopLive() {
        relay.stopLive()
    }

    suspend fun sendPresence(channel: String, key: ByteArray, plaintext: String) {
        val data = Base64.encode(E2ee.aesEncrypt(key, plaintext.encodeToByteArray()))
        relay.sendLive(json.encodeToString(PresenceMsg("presence", channel, data)))
    }

    suspend fun liveAppend(channel: String, key: ByteArray, items: List<String>): Boolean {
        if (!relay.isLive) return false
        val blobs = items.map { Base64.encode(E2ee.aesEncrypt(key, it.encodeToByteArray())) }
        return relay.sendLive(json.encodeToString(AppendMsg("append", channel, blobs)))
    }

    // --- WebSocket RPCs (register / getkey / append / pull) ---

    /** Outcome of a single `append` RPC, distinguishing a 409 CAS conflict from transport errors. */
    internal sealed interface AppendResult {
        data class Ok(val seq: Int) : AppendResult

        data class Conflict(val currentSeq: Int) : AppendResult

        data object Failed : AppendResult
    }

    internal suspend fun appendEntry(
        channel: String,
        ciphertext: String,
        expectedSeq: Int? = null,
    ): AppendResult {
        val reqId = relay.nextReqId()
        val payload = json.encodeToString(
            AppendRpcReq(
                op = "append",
                reqId = reqId,
                channel = channel,
                ciphertext = ciphertext,
                expectedSeq = expectedSeq,
            ),
        )
        val resp = relay.callRpc(reqId, payload) ?: return AppendResult.Failed
        return when {
            resp.ok && resp.status == STATUS_OK && resp.seq != null -> AppendResult.Ok(resp.seq)
            !resp.ok && resp.status == STATUS_CONFLICT && resp.seq != null -> AppendResult.Conflict(resp.seq)
            else -> AppendResult.Failed
        }
    }

    internal suspend fun append(channel: String, blobs: List<String>): Int? =
        append(channel, blobs, expectedSeq = null)

    internal suspend fun append(channel: String, blobs: List<String>, expectedSeq: Int?): Int? {
        if (blobs.isEmpty()) return 0
        var lastSeq: Int? = null
        var nextExpected = expectedSeq
        val allowCasRetry = expectedSeq == null
        for (blob in blobs) {
            val seq = appendSingle(channel, blob, nextExpected, allowCasRetry) ?: return null
            lastSeq = seq
            if (nextExpected != null) nextExpected = seq
        }
        return lastSeq
    }

    private suspend fun appendSingle(
        channel: String,
        ciphertext: String,
        initialExpected: Int?,
        allowCasRetry: Boolean,
    ): Int? {
        var expected = initialExpected
        repeat(MAX_CAS_RETRIES + 1) { attempt ->
            when (val res = appendEntry(channel, ciphertext, expected)) {
                is AppendResult.Ok -> return res.seq
                is AppendResult.Conflict -> {
                    if (!allowCasRetry || attempt >= MAX_CAS_RETRIES) return null
                    expected = res.currentSeq
                }
                AppendResult.Failed -> return null
            }
        }
        return null
    }

    internal suspend fun pull(channel: String, since: Int): PullResp? {
        val reqId = relay.nextReqId()
        val payload = json.encodeToString(
            PullRpcReq(op = "pull", reqId = reqId, channel = channel, since = since),
        )
        val resp = relay.callRpc(reqId, payload) ?: return null
        if (!resp.ok || resp.status != STATUS_OK) return null
        val entries = resp.entries ?: emptyList()
        val seq = resp.seq ?: entries.maxOfOrNull { it.seq } ?: since
        return PullResp(actions = entries.map { it.ciphertext }, seq = seq)
    }

    @Serializable
    private data class RegisterRpcReq(
        val op: String,
        @SerialName("req_id") val reqId: String,
        val id: String,
        val bundle: String,
    )

    @Serializable
    private data class GetKeyRpcReq(
        val op: String,
        @SerialName("req_id") val reqId: String,
        val id: String,
    )

    @Serializable
    private data class AppendRpcReq(
        val op: String,
        @SerialName("req_id") val reqId: String,
        val channel: String,
        val ciphertext: String,
        @SerialName("expected_seq") val expectedSeq: Int?,
    )

    @Serializable
    private data class PullRpcReq(
        val op: String,
        @SerialName("req_id") val reqId: String,
        val channel: String,
        val since: Int,
    )

    @Serializable
    internal data class PullResp(val actions: List<String> = emptyList(), val seq: Int = 0)

    /** Document action exchanged over the sync channel; a flattened snapshot by default. */
    @Serializable data class DocAction(val type: String = "snapshot", val flat: String = "")

    /** A document-sharing invite: the doc, its key and the invited role. */
    @Serializable data class Invite(
        val docId: String,
        val key: String,
        val title: String,
        val charMode: Boolean = false,
        val role: String = "editor",
        val ownerKey: String = "",
        val charKind: String = "",
    )

    /** A request to join a document, sealed to the owner. Public ids only — no key. */
    @Serializable data class JoinRequest(
        val kind: String = "req",
        val docId: String,
        val requesterId: String,
        val name: String = "",
    )

    /** Peeks the discriminator on an inbox blob so invites and requests can share the channel. */
    @Serializable private data class InboxEnvelope(val kind: String = "")

    /** Invites Result: a list implementation for invites result. */
    class InvitesResult(val invites: List<Invite>, val seq: Int)
    /** Inbox Result: a list implementation for inbox result. */
    class InboxResult(val invites: List<Invite>, val requests: List<JoinRequest>, val seq: Int)
    /** Doc Actions Result: a list implementation for doc actions result. */
    class DocActionsResult(val items: List<String>, val seq: Int)

    @Serializable private data class SubMsg(val t: String, val channel: String)
    @Serializable private data class PresenceMsg(val t: String, val channel: String, val data: String)
    @Serializable private data class AppendMsg(val t: String, val channel: String, val actions: List<String>)

    @Serializable internal data class LiveMsg(
        val t: String = "",
        val channel: String = "",
        val actions: List<String> = emptyList(),
        val seq: Int = 0,
        val data: String = "",
    )

    /** Parses an incoming live-channel message, or null when malformed. */
    internal fun parseLive(raw: String): LiveMsg? = runCatching { json.decodeFromString<LiveMsg>(raw) }.getOrNull()
}
