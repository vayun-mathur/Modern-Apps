@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.games.voxels.network

import android.content.Context
import com.vayunmathur.e2ee.E2ee
import com.vayunmathur.e2ee.E2eeKeyStore
import com.vayunmathur.e2ee.Pqc
import com.vayunmathur.e2ee.PqcIdentity
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.uuid.Uuid

/**
 * Encrypted relay client for online voxel worlds — the transport half of multiplayer.
 *
 * This is the voxels twin of `OfficeSync`: same untrusted-relay model (a dumb append-only
 * log keyed by string channels over `wss://api.maproj.org/voxels/ws` with JSON RPCs for
 * `register`, `getkey`, `append`, and `pull` plus live `sub`/`append`/`presence` frames),
 * same PQC identity + AES-256-GCM content encryption. All confidentiality, authenticity
 * and authorization are enforced client-side; the relay only ever sees ciphertext.
 *
 * Channels used per world:
 *  - `world:<id>`     — the authoritative op/snapshot log (host writes snapshots, clients write intents)
 *  - `inbox:<device>` — PQC-sealed invites addressed to a specific device
 *  - `members:<id>`   — the owner-signed roster (who may join / edit)
 *
 * Player transforms ride the ephemeral WebSocket `presence` channel and are never persisted.
 */
// Sync protocol surface: one function per endpoint/operation by design.
@Suppress("TooManyFunctions")
object VoxelsSync {
    private const val TAG = "VoxelsSync"
    private const val WS_URL = "wss://api.maproj.org/voxels/ws"
    private const val STATUS_OK = 200
    private val STATUS_SUCCESS = 200..299
    private const val STATUS_CONFLICT = 409
    private const val MAX_CAS_RETRIES = 3

    private val json = Json { ignoreUnknownKeys = true }
    private val relay = VoxelsRelaySocket(WS_URL, TAG, json)

    private lateinit var identity: PqcIdentity
    var deviceId: String = ""
        private set
    private var initialized = false
    private val initMutex = Mutex()

    /** WebSocket transport seam: null uses `webSocket`; tests install a fake. */
    internal var wsTransport: VoxelsWsTransport?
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
        relay.rpcTimeoutMs = VoxelsRelaySocket.DEFAULT_RPC_TIMEOUT_MS
    }

    private class DataStoreKeyStore(private val ds: DataStoreUtils) : E2eeKeyStore {
        override suspend fun getBytes(name: String): ByteArray? = ds.getByteArrayAwait(name)
        override suspend fun setBytes(name: String, value: ByteArray, onlyIfAbsent: Boolean) =
            ds.setByteArray(name, value, onlyIfAbsent)
    }

    /** Idempotent: loads/creates PQC identity and registers it with the relay. */
    suspend fun init(context: Context): Boolean {
        if (initialized) return true
        return initMutex.withLock {
            if (initialized) return@withLock true
            val ds = DataStoreUtils.getInstance(context)
            identity = PqcIdentity.loadOrCreate(DataStoreKeyStore(ds), "voxels")
            var id = ds.getStringAwait("voxelsDeviceId")
            if (id == null) {
                id = Uuid.random().toString()
                ds.setString("voxelsDeviceId", id, true)
            }
            deviceId = ds.getStringAwait("voxelsDeviceId") ?: id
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

    /** Fetches a peer's public bundle by device id (needed to seal invites / verify their signatures). */
    suspend fun getKey(id: String): ByteArray? {
        val reqId = relay.nextReqId()
        val payload = json.encodeToString(GetKeyRpcReq(op = "getkey", reqId = reqId, id = id))
        val resp = relay.callRpc(reqId, payload) ?: return null
        val bundleB64 = resp.bundle
        // The relay is untrusted: a non-Base64 200 body is no key, not a crash.
        return if (resp.ok && resp.status == STATUS_OK && bundleB64 != null) {
            runCatching { Base64.decode(bundleB64) }.getOrNull()
        } else {
            null
        }
    }

    fun newWorldKey(): ByteArray = E2ee.newContentKey()
    fun newWorldId(): String = Uuid.random().toString()

    // --- World op/snapshot log (AES-encrypted string ops, mirroring office doc actions) ---

    /** Appends AES-encrypted op/snapshot strings to a world's log; returns the new sequence, or null. */
    suspend fun appendWorldOps(worldId: String, key: ByteArray, items: List<String>): Int? {
        val blobs = items.map { Base64.encode(E2ee.aesEncrypt(key, it.encodeToByteArray())) }
        return append("world:$worldId", blobs)
    }

    /** Pulls + decrypts a world's op/snapshot log from [since]; undecryptable entries are skipped. */
    suspend fun pullWorldOps(worldId: String, key: ByteArray, since: Int): OpsResult {
        val p = pull("world:$worldId", since) ?: return OpsResult(emptyList(), since)
        val items = p.actions.mapNotNull { b ->
            runCatching { E2ee.aesDecrypt(key, Base64.decode(b)).decodeToString() }.getOrNull()
        }
        return OpsResult(items, p.seq)
    }

    // --- Invites (PQC-sealed to the recipient's inbox) ---

    /** Seals a world invite to [recipientId]'s inbox (carries name + seed + AES key + owner bundle). */
    suspend fun sendInvite(
        recipientId: String,
        worldId: String,
        key: ByteArray,
        name: String,
        seed: Int,
        role: String,
        ownerKeyB64: String,
        ownerDeviceId: String,
    ): Boolean {
        val peerBundle = getKey(recipientId) ?: return false
        val invite = json.encodeToString(
            Invite(worldId, Base64.encode(key), name, seed, role, ownerKeyB64, ownerDeviceId),
        )
        val blob = Base64.encode(Pqc.encryptTo(peerBundle, invite.encodeToByteArray()))
        return append("inbox:$recipientId", listOf(blob)) != null
    }

    /** Pulls + unseals invites addressed to this device from [since]. */
    suspend fun pullInvites(since: Int): InvitesResult {
        val inbox = pullInbox(since)
        return InvitesResult(inbox.invites, inbox.seq)
    }

    /**
     * Sends a PQC-sealed join request to a world owner's inbox. Carries only public ids
     * (never the AES world key); the host approves with one tap, which triggers the
     * existing seal-to-recipient [sendInvite]. Rides the same `inbox:<ownerId>` channel
     * as invites — distinguished by the `kind:"req"` discriminator (see [pullInbox]).
     */
    suspend fun sendJoinRequest(ownerId: String, worldId: String, requesterId: String, name: String): Boolean {
        val ownerBundle = getKey(ownerId) ?: return false
        val req = json.encodeToString(JoinRequest(worldId = worldId, requesterId = requesterId, name = name))
        val blob = Base64.encode(Pqc.encryptTo(ownerBundle, req.encodeToByteArray()))
        return append("inbox:$ownerId", listOf(blob)) != null
    }

    /**
     * Tolerant inbox reader: decrypts each blob and sorts it into invites (default kind,
     * for backward compatibility) vs join requests (`kind:"req"`). Unparseable/foreign
     * blobs are skipped so one bad item never drops the batch.
     */
    suspend fun pullInbox(since: Int): InboxResult {
        val p = pull("inbox:$deviceId", since) ?: return InboxResult(emptyList(), emptyList(), since)
        val invites = mutableListOf<Invite>()
        val requests = mutableListOf<JoinRequest>()
        for (b in p.actions) {
            val plain = runCatching { identity.decrypt(Base64.decode(b)) }.getOrNull() ?: continue
            when (val item = parseInboxItem(plain.decodeToString())) {
                is InboxItem.InviteItem -> invites.add(item.invite)
                is InboxItem.RequestItem -> requests.add(item.request)
                null -> Unit
            }
        }
        return InboxResult(invites, requests, p.seq)
    }

    /** One decrypted inbox blob, sorted into an invite or a join request. */
    internal sealed interface InboxItem {
        /** A sealed world invite. */
        data class InviteItem(val invite: Invite) : InboxItem

        /** A sealed request to join a world. */
        data class RequestItem(val request: JoinRequest) : InboxItem
    }

    /**
     * Sorts one decrypted inbox text into an invite or a join request; null for anything else.
     * A request is recognised by its `kind:"req"` discriminator, or — for blobs sealed by
     * builds that omitted the default-valued `kind` from the wire — by its `requesterId`,
     * which invites never carry. The inbox is always pulled from 0, so those legacy blobs
     * would otherwise be misread as invites and dropped on every refresh.
     */
    internal fun parseInboxItem(text: String): InboxItem? {
        val envelope = runCatching { json.decodeFromString<InboxEnvelope>(text) }.getOrNull()
        val isRequest = envelope?.kind == "req" || !envelope?.requesterId.isNullOrBlank()
        return if (isRequest) {
            runCatching { json.decodeFromString<JoinRequest>(text) }.getOrNull()
                ?.takeIf { it.worldId.isNotBlank() && it.requesterId.isNotBlank() }
                ?.let { InboxItem.RequestItem(it) }
        } else {
            runCatching { json.decodeFromString<Invite>(text) }.getOrNull()
                ?.takeIf {
                    it.worldId.isNotBlank() &&
                        it.key.isNotBlank() &&
                        VoxelsRoles.canEdit(it.role) &&
                        runCatching { Base64.decode(it.key) }.isSuccess
                }
                ?.let { InboxItem.InviteItem(it) }
        }
    }

    // --- Owner-signed roster on the (world-key-encrypted) members channel ---

    /** Canonical bytes an owner signs for a member record (binds id + role to the world). */
    fun memberSigningBytes(worldId: String, m: Member): ByteArray =
        "$worldId|${m.id}|${m.role}".encodeToByteArray()

    /** Appends AES-encrypted member records to `members:<worldId>` (owner writes these). */
    suspend fun appendMembers(worldId: String, key: ByteArray, items: List<String>): Int? {
        val blobs = items.map { Base64.encode(E2ee.aesEncrypt(key, it.encodeToByteArray())) }
        return append("members:$worldId", blobs)
    }

    /** Pulls + decrypts all member records for a world (verification is the caller's job). */
    suspend fun pullMembers(worldId: String, key: ByteArray): List<String> {
        val p = pull("members:$worldId", 0) ?: return emptyList()
        return p.actions.mapNotNull { b ->
            runCatching { E2ee.aesDecrypt(key, Base64.decode(b)).decodeToString() }.getOrNull()
        }
    }

    /** Owner-signs + records a set of member records (owner only; enforced by whoever holds the key). */
    suspend fun recordMembers(worldId: String, key: ByteArray, members: List<Member>): Boolean {
        val items = members.map { m ->
            val sig = Base64.encode(sign(memberSigningBytes(worldId, m)))
            json.encodeToString(SignedMember(m, sig))
        }
        return appendMembers(worldId, key, items) != null
    }

    /** Reads + verifies the roster: only records with a valid OWNER signature are honored. Returns
     *  device id → role. */
    suspend fun fetchRoster(worldId: String, key: ByteArray, ownerBundle: ByteArray): Map<String, String> =
        verifiedRoster(worldId, pullMembers(worldId, key), ownerBundle)

    /**
     * Verifies decrypted member [items] for [worldId] against [ownerBundle]; only records with a
     * valid OWNER signature are honored. Split from [fetchRoster] so the verification rules can be
     * unit-tested without the relay.
     */
    internal suspend fun verifiedRoster(
        worldId: String,
        items: List<String>,
        ownerBundle: ByteArray,
    ): Map<String, String> = verifiedRoster(worldId, items) { data, sig -> verify(ownerBundle, data, sig) }

    /** [verifiedRoster] with the signature check injected, so it can be unit-tested without a key. */
    internal suspend fun verifiedRoster(
        worldId: String,
        items: List<String>,
        verify: suspend (data: ByteArray, sig: ByteArray) -> Boolean,
    ): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (item in items) {
            val sm = runCatching { json.decodeFromString<SignedMember>(item) }.getOrNull()
            // A record whose signature is not even Base64 is just another unverifiable
            // record: skip it like a bad signature, never let it abort the whole roster
            // (the members channel is append-only, so one poisoned entry would otherwise
            // reject every legitimate editor on every refresh, forever).
            val sig = sm?.let { runCatching { Base64.decode(it.sig) }.getOrNull() }
            if (sm != null && sig != null && verify(memberSigningBytes(worldId, sm.member), sig)) {
                map[sm.member.id] = sm.member.role
            }
        }
        return map
    }

    // --- Identity / signing helpers (roster + signed-op authorization live in the consumer) ---

    suspend fun securityCode(peerBundle: ByteArray): String? =
        runCatching { Pqc.securityCode(identity.publicBundle, peerBundle) }.getOrNull()

    val publicBundle: ByteArray get() = identity.publicBundle
    suspend fun sign(data: ByteArray): ByteArray = identity.sign(data)
    suspend fun verify(publicBundle: ByteArray, data: ByteArray, signature: ByteArray): Boolean =
        Pqc.verify(publicBundle, data, signature)
    suspend fun seal(bundle: ByteArray, data: ByteArray): ByteArray = Pqc.encryptTo(bundle, data)
    suspend fun unseal(data: ByteArray): ByteArray = identity.decrypt(data)
    suspend fun appendRaw(channel: String, items: List<String>): Int? = append(channel, items)
    suspend fun pullRaw(channel: String, since: Int): List<String> = pull(channel, since)?.actions ?: emptyList()

    // --- Live sync + presence over WebSocket ---

    /** Subscribes to [channel] over the relay WebSocket with exponential-backoff reconnects. */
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

    /** True while the live WebSocket is connected — the host-reachability signal for the join gate. */
    val isLive: Boolean get() = relay.isLive

    /** Broadcasts an AES-encrypted ephemeral presence frame (player transform); never persisted. */
    suspend fun sendPresence(channel: String, key: ByteArray, plaintext: String) {
        val data = Base64.encode(E2ee.aesEncrypt(key, plaintext.encodeToByteArray()))
        relay.sendLive(json.encodeToString(PresenceMsg("presence", channel, data)))
    }

    /** Appends AES-encrypted ops over the live socket (instant fan-out); false if not connected. */
    suspend fun liveAppend(channel: String, key: ByteArray, items: List<String>): Boolean {
        if (!relay.isLive) return false
        val blobs = items.map { Base64.encode(E2ee.aesEncrypt(key, it.encodeToByteArray())) }
        return relay.sendLive(json.encodeToString(AppendMsg("append", channel, blobs)))
    }

    fun parseLive(raw: String): LiveMsg? = runCatching { json.decodeFromString<LiveMsg>(raw) }.getOrNull()
    fun decrypt(key: ByteArray, b64: String): String? =
        runCatching { E2ee.aesDecrypt(key, Base64.decode(b64)).decodeToString() }.getOrNull()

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

    /** An invite to a shared world: carries everything a client needs to open it. */
    @Serializable data class Invite(
        val worldId: String,
        val key: String,
        val name: String,
        val seed: Int = 0,
        val role: String = VoxelsRoles.EDITOR,
        val ownerKey: String = "",
        val ownerDeviceId: String = "",
    )

    /** A request to join a world, sealed to the owner. Public ids only — no key. */
    @Serializable data class JoinRequest(
        // Always written: the inbox sorts on this discriminator, and a default-valued
        // property would otherwise be omitted from the wire (see parseInboxItem).
        @EncodeDefault val kind: String = "req",
        val worldId: String,
        val requesterId: String,
        val name: String = "",
    )

    /** Peeks the discriminator on an inbox blob so invites and requests can share the channel. */
    @Serializable private data class InboxEnvelope(val kind: String = "", val requesterId: String = "")

    /** An author-signed op/snapshot batch: author id, signature over [ops], and the ops JSON. */
    @Serializable data class SignedOp(val author: String, val sig: String, val ops: String)

    /** A world member + their role, distributed as owner-signed records on the members channel. */
    @Serializable data class Member(val id: String, val name: String = "", val role: String = VoxelsRoles.EDITOR)

    /** An owner-signed member record (only records with a valid owner signature are honored). */
    @Serializable data class SignedMember(val member: Member, val sig: String)

    /** Pending world invites plus the relay cursor they were read at. */
    class InvitesResult(val invites: List<Invite>, val seq: Int)
    /** Inbox contents — invites and join requests — plus the relay cursor. */
    class InboxResult(val invites: List<Invite>, val requests: List<JoinRequest>, val seq: Int)
    /** Pulled world operations plus the relay cursor. */
    class OpsResult(val items: List<String>, val seq: Int)

    @Serializable private data class SubMsg(val t: String, val channel: String)
    @Serializable private data class PresenceMsg(val t: String, val channel: String, val data: String)
    @Serializable private data class AppendMsg(val t: String, val channel: String, val actions: List<String>)

    /** Ephemeral live-relay message carrying presence or channel actions; never persisted. */
    @Serializable data class LiveMsg(
        val t: String = "",
        val channel: String = "",
        val actions: List<String> = emptyList(),
        val seq: Int = 0,
        val data: String = "",
    )
}

/** World access roles — enforced entirely client-side via signature checks (relay is a pure log).
 *  Voxels worlds have no viewers: the owner (host) and invited editors can all build. */
object VoxelsRoles {
    const val OWNER = "owner"
    const val EDITOR = "editor"
    fun canEdit(role: String) = role == OWNER || role == EDITOR
}
