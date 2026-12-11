@file:OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)

package com.vayunmathur.games.voxels.network

import android.content.Context
import com.vayunmathur.e2ee.Pqc
import com.vayunmathur.games.voxels.domain.NetFailure
import com.vayunmathur.games.voxels.domain.NetStatus
import com.vayunmathur.games.voxels.domain.netStatusOf
import com.vayunmathur.games.voxels.util.VoxelsNative
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONException
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.encoding.Base64

/**
 * Online multiplayer pump: bridges the Rust net queues to the encrypted relay for one session.
 *
 * World-log ops are signed (SignedOp{author,sig,ops}) so peers can authenticate them; player
 * transforms ride ephemeral, unsigned presence. Confidentiality comes from the world AES key (only
 * members hold it); the relay only ever sees ciphertext.
 *
 * Moved out of MainActivity unchanged in its security logic; it now also reports connection state
 * ([NetStatus], including why a session can't start) and the peer list for the HUD.
 */
class MultiplayerPump private constructor(
    private val p: Params,
    private val myId: String,
    private val key: ByteArray,
    private val ownerBundle: ByteArray?,
) {
    /** What MainActivity knows about the session from its launch intent. */
    data class Params(
        val worldId: String,
        val worldKeyB64: String,
        val ownerDevice: String,
        val role: Int,
        val worldName: String,
    )

    private val channel = "world:${p.worldId}"
    private val isHost get() = p.role == ROLE_HOST

    // Host: the authorized member set (all editors — no viewers) + each member's public bundle, so
    // every client op is signature-verified, not just role-gated by id.
    private val roster: MutableSet<String> = Collections.synchronizedSet(HashSet())
    private val bundles = ConcurrentHashMap<String, ByteArray>()

    // Persisted outbound world ops (see PendingOps.kt). run() swaps in the DataStore-backed
    // store before the loop starts; the in-memory default keeps reflective/unit-constructed
    // pumps functional. liveSender is a seam so tests can drive ack/failure without a socket.
    internal var pendingStore: PendingOpsStore = InMemoryPendingOpsStore()
    internal var onPendingCount: (Int) -> Unit = {}
    internal var liveSender: suspend (List<String>) -> Boolean = { ops ->
        VoxelsSync.liveAppend(channel, key, ops)
    }
    private val outboundQueue by lazy {
        PendingOpQueue(pendingStore, liveSender).apply {
            onSendFailure = { e -> Log.status(TAG, "Pending op batch send failed; retaining queue", e) }
        }
    }

    /** Entry point and session setup. */
    companion object {
        private const val TAG = "MultiplayerPump"
        private const val ROLE_HOST = 1
        private const val ROLE_CLIENT = 2
        private const val PUMP_MS = 80L
        // Re-read the roster about every 10 s so newly invited editors are accepted mid-session.
        private const val ROSTER_EVERY = 125
        private const val MAX_PRESENCE_CHARS = 4096
        private const val MAX_SIGNED_OP_CHARS = 4 * 1024 * 1024

        /** Runs the pump until the calling coroutine is cancelled. */
        @Suppress("TooGenericExceptionCaught")
        suspend fun run(
            context: Context,
            params: Params,
            onStatus: (NetStatus) -> Unit,
            onPeers: (String) -> Unit,
            onPending: (Int) -> Unit = {},
        ) {
            onStatus(NetStatus.Connecting)
            val initOk = try {
                VoxelsSync.init(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "VoxelsSync.init failed", e)
                false
            }
            if (!initOk) {
                onStatus(NetStatus.Failed(NetFailure.SERVER_UNREACHABLE)); return
            }
            val myId = VoxelsSync.deviceId
            VoxelsNative.runSafely("nativeSetDevice") { VoxelsNative.nativeSetDevice(myId) }
            val key = runCatching { Base64.decode(params.worldKeyB64) }.getOrNull()
            if (key == null) { onStatus(NetStatus.Failed(NetFailure.BAD_INVITE)); return }
            // Owner bundle: the host is the owner; a client fetches it once to verify host ops.
            val ownerBundle = if (params.role == ROLE_HOST) VoxelsSync.publicBundle
            else try {
                VoxelsSync.getKey(params.ownerDevice)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "Failed to fetch owner public bundle", e)
                null
            }
            if (ownerBundle == null) { onStatus(NetStatus.Failed(NetFailure.HOST_UNVERIFIED)); return }
            MultiplayerPump(params, myId, key, ownerBundle).also { pump ->
                pump.pendingStore = DataStorePendingOpsStore(DataStoreUtils.getInstance(context), params.worldId)
                pump.onPendingCount = onPending
            }.loop(onStatus, onPeers)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun refreshRoster() {
        val members = try {
            VoxelsSync.fetchRoster(p.worldId, key, VoxelsSync.publicBundle)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(TAG, "Roster refresh failed", e)
            null
        }
        members?.forEach { (id, _) ->
            roster.add(id)
            if (!bundles.containsKey(id)) VoxelsSync.getKey(id)?.let { bundles[id] = it }
        }
    }

    // Verify + gate an incoming signed op, then hand the inner NetMsg to the engine. Each early
    // return rejects one distinct failure (bad author, bad roster, bad signature); splitting would
    // scatter a single security check.
    @Suppress("ReturnCount", "TooGenericExceptionCaught")
    private fun handleSignedOp(scope: CoroutineScope, plain: String) {
        if (plain.length > MAX_SIGNED_OP_CHARS) {
            Log.status(TAG, "Dropped oversized signed op (${plain.length} chars)")
            return
        }
        try {
            val so = JSONObject(plain)
            val author = so.optString("author")
            val sig = so.optString("sig")
            val ops = so.optString("ops")
            if (author.isEmpty() || ops.isEmpty() || author == myId) return
            if (p.role == ROLE_CLIENT) {
                // Client applies only owner-signed authoritative state.
                if (author != p.ownerDevice) return
                val ob = ownerBundle ?: return
                if (!verify(ob, ops, sig)) return
            } else {
                // Host: author must be a rostered member AND the op must carry a valid signature from
                // that member's bundle. On a cache miss, fetch it for next time and drop this op (the
                // client resends as chunks stay dirty).
                if (!roster.contains(author)) return
                val ab = bundles[author]
                if (ab == null) { fetchBundleLater(scope, author); return }
                if (!verify(ab, ops, sig)) return
            }
            VoxelsNative.netPushInbound(ops)
        } catch (e: JSONException) {
            Log.debug(TAG, "Dropped malformed signed op JSON", e)
        } catch (e: RuntimeException) {
            Log.error(TAG, "Failed handling signed op", e)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun fetchBundleLater(scope: CoroutineScope, author: String) {
        scope.launch(Dispatchers.IO) {
            val fetched = try {
                VoxelsSync.getKey(author)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(TAG, "Failed to fetch peer bundle for $author", e)
                null
            }
            fetched?.let { bundles[author] = it }
        }
    }

    private fun verify(bundle: ByteArray, ops: String, sig: String): Boolean =
        runCatching { Pqc.verify(bundle, ops.encodeToByteArray(), Base64.decode(sig)) }.getOrDefault(false)

    @Suppress("TooGenericExceptionCaught")
    private fun handlePresence(plain: String) {
        if (plain.length > MAX_PRESENCE_CHARS) {
            Log.debug(TAG, "Dropped oversized presence frame (${plain.length} chars)")
            return
        }
        try {
            val e = JSONObject(plain)
            if (e.optString("from") == myId) return
            val m = e.getJSONObject("m")
            // Presence frames are unsigned, so only ephemeral PlayerTransform poses may cross
            // into the engine here; world edits/snapshots must arrive via handleSignedOp.
            if (m.optString("type") != "PlayerTransform") return
            VoxelsNative.netPushInbound(m.toString())
        } catch (e: JSONException) {
            Log.debug(TAG, "Dropped malformed presence JSON", e)
        } catch (e: RuntimeException) {
            Log.debug(TAG, "Failed handling presence frame", e)
        }
    }

    private suspend fun signed(opsJson: String): String {
        val sig = Base64.encode(VoxelsSync.sign(opsJson.encodeToByteArray()))
        return JSONObject().put("author", myId).put("sig", sig).put("ops", opsJson).toString()
    }

    private fun startLive(scope: CoroutineScope, onConnected: () -> Unit) {
        VoxelsSync.startLive(
            scope = scope,
            channel = channel,
            onConnected = {
                onConnected()
                // A client announces itself (signed) so the host streams the world + snapshot.
                if (!isHost) {
                    val joinOps = JSONObject().put("type", "Join").put("device", myId)
                        .put("name", p.worldName).toString()
                    VoxelsSync.liveAppend(channel, key, listOf(signed(joinOps)))
                }
            },
            onMessage = { raw ->
                val msg = VoxelsSync.parseLive(raw)
                if (msg != null) when (msg.t) {
                    "actions" -> for (b in msg.actions) VoxelsSync.decrypt(key, b)?.let { handleSignedOp(scope, it) }
                    "presence" -> VoxelsSync.decrypt(key, msg.data)?.let { handlePresence(it) }
                }
            },
        )
    }

    // Ships everything the engine queued: transforms as presence, the rest as signed world ops.
    // World ops go through the persisted PendingOpQueue: signed ops are saved before the send
    // attempt and cleared only when liveAppend succeeds, so a down socket no longer drains-and-
    // drops them — the next tick (e.g. after reconnect) replays them in order. Presence stays
    // ephemeral/best-effort: a dropped transform is superseded by the next one.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun flushOutbound() {
        // Binary local drain (OutboundFrame): chunk payloads arrive as raw
        // bytes, no JSONArray of numbers. Signed-op strings are reconstructed
        // byte-identically before signing, so persistence/relay are unchanged.
        val raw = VoxelsNative.runSafely("netDrainOutboundBin", ByteArray(0)) {
            VoxelsNative.netDrainOutboundBin()
        }
        try {
            val ops = ArrayList<String>()
            for (msg in OutboundFrame.decode(raw)) {
                when (msg) {
                    is OutboundFrame.Msg.TransformJson ->
                        VoxelsSync.sendPresence(
                            channel, key,
                            JSONObject().put("from", myId).put("m", JSONObject(msg.text)).toString()
                        )
                    is OutboundFrame.Msg.Chunk -> ops.add(signed(msg.toOpsJson()))
                    // Non-chunk ops keep the old JSONObject re-serialisation,
                    // so their signed strings are exactly as before.
                    is OutboundFrame.Msg.SignedJson -> ops.add(signed(JSONObject(msg.text).toString()))
                }
            }
            // Always flush (even with no new ops) so persisted ops replay on reconnect.
            onPendingCount(outboundQueue.enqueueAndFlush(ops))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error(TAG, "Failed to flush outbound multiplayer ops", e)
        }
    }

    private suspend fun loop(onStatus: (NetStatus) -> Unit, onPeers: (String) -> Unit) = coroutineScope {
        roster.add(p.ownerDevice); roster.add(myId)
        bundles[myId] = VoxelsSync.publicBundle
        ownerBundle?.let { bundles[p.ownerDevice] = it }
        if (isHost) refreshRoster()
        val everConnected = AtomicBoolean(false)
        // Surface ops persisted by a previous pump/process before the first flush replays them.
        onPendingCount(outboundQueue.pendingCount())
        startLive(this) { everConnected.set(true) }
        try {
            var tick = 0
            while (isActive) {
                tick++
                if (isHost && tick % ROSTER_EVERY == 0) refreshRoster()
                flushOutbound()
                onStatus(netStatusOf(VoxelsSync.isLive, everConnected.get()))
                onPeers(VoxelsNative.runSafely("getPeersJson", "[]") { VoxelsNative.getPeersJson() })
                delay(PUMP_MS)
            }
        } finally {
            VoxelsSync.stopLive()
        }
    }
}
