package com.vayunmathur.library.wearlink.conduit

import com.vayunmathur.library.wearlink.StreamHeader

/** Local client endpoint the router delivers inbound traffic to. Pure: no Android types. */
interface ConduitDownstream {
    fun deliverMessage(
        path: String,
        body: ByteArray,
    ): Boolean

    fun deliverData(
        path: String,
        body: ByteArray,
    ): Boolean

    fun deliverStatus(
        state: String,
        peerLabel: String?,
        reason: String?,
    ): Boolean

    /** Accept an inbound stream; false refuses it. Chunks/close follow by stream id. */
    fun deliverStreamOpen(
        streamId: Long,
        path: String,
        header: StreamHeader,
    ): Boolean

    fun deliverStreamChunk(
        streamId: Long,
        body: ByteArray,
    ): Boolean

    fun deliverStreamClose(
        streamId: Long,
        verified: Boolean,
    ): Boolean
}

/** Peer endpoint (the single WearLinkNode) the router forwards outbound traffic to. */
interface ConduitUpstream {
    fun sendMessage(
        path: String,
        body: ByteArray,
        requireAck: Boolean,
    ): Boolean

    fun putData(
        path: String,
        body: ByteArray,
    ): Boolean

    fun sendStream(
        path: String,
        header: StreamHeader,
        chunks: List<ByteArray>,
    ): Boolean
}

/** Per-app traffic counters surfaced by the Watch status UI. */
data class ConduitCounters(
    val messagesOut: Long = 0,
    val messagesIn: Long = 0,
    val dataOut: Long = 0,
    val dataIn: Long = 0,
    val streamsOut: Long = 0,
    val streamsIn: Long = 0,
    val queuedDropped: Long = 0,
)

/**
 * Pure routing core of the conduit, shared verbatim by the phone and
 * watch services and unit-tested with fake messengers (sinks).
 *
 * Holds: registrations by appId; the latest verified data item per
 * (appId, path), replayed to a client the moment it registers; a bounded
 * per-appId queue of messages that arrived for an app with no local
 * registration (flushed on register, oldest dropped past the bound);
 * inbound stream routing by stream id; and link-status fan-out to every
 * registered client. Outbound traffic whose route key does not match the
 * sending registration is refused, so one app cannot speak for another.
 * All methods are synchronized; sinks are called under the lock and must
 * not block (Messenger sends satisfy this). Iterations that call sinks run
 * over snapshots, so a sink may safely reenter (register/unregister/publish)
 * while a fan-out or replay is in flight.
 */
class ConduitRouter(
    private val maxQueuedPerApp: Int = DEFAULT_MAX_QUEUED_PER_APP,
    private val upstream: ConduitUpstream,
) {
    companion object {
        const val DEFAULT_MAX_QUEUED_PER_APP = 32
    }

    private data class QueuedMessage(
        val path: String,
        val body: ByteArray,
    )

    private val clients = mutableMapOf<String, ConduitDownstream>()
    private val packages = mutableMapOf<String, String>()
    private val dataCache = mutableMapOf<Pair<String, String>, ByteArray>()
    private val queues = mutableMapOf<String, ArrayDeque<QueuedMessage>>()
    private val inboundStreams = mutableMapOf<Long, String>()
    private val outboundStreams = mutableMapOf<Long, Pair<String, MutableList<ByteArray>>>()
    private val outboundHeaders = mutableMapOf<Long, Pair<String, StreamHeader>>()
    private val counters = mutableMapOf<String, ConduitCounters>()
    private var linkState: String = ConduitProtocol.STATUS_STOPPED
    private var linkPeer: String? = null
    private var linkReason: String? = null

    @Synchronized
    fun registeredApps(): Set<String> = clients.keys.toSet()

    @Synchronized
    fun countersSnapshot(): Map<String, ConduitCounters> = counters.toMap()

    /** appId -> package for every app that has ever registered with a package. */
    @Synchronized
    fun registeredPackages(): Map<String, String> = packages.toMap()

    /** Copy of the latest data item per (appId, path), for persistence. */
    @Synchronized
    fun cachedDataSnapshot(): Map<Pair<String, String>, ByteArray> = dataCache.toMap()

    /** Seed the cache from a persistent store at host start (latest-wins per key). */
    @Synchronized
    fun restoreCachedData(items: Map<Pair<String, String>, ByteArray>) {
        dataCache.putAll(items)
    }

    @Synchronized
    fun cachedDataCount(): Int = dataCache.size

    /** Register [appId]; replays its cached data and queued messages, then current status. */
    @Synchronized
    fun register(
        appId: String,
        downstream: ConduitDownstream,
        callerPackage: String? = null,
    ) {
        if (appId.isEmpty()) return
        clients[appId] = downstream
        if (!callerPackage.isNullOrEmpty()) packages[appId] = callerPackage
        counters.putIfAbsent(appId, ConduitCounters())
        // Replay a snapshot: delivering may reenter the router (e.g. the
        // downstream publishing its own data), which mutates dataCache.
        for ((key, body) in dataCache.filterKeys { it.first == appId }) {
            downstream.deliverData(key.second, body)
        }
        queues.remove(appId)?.let { queued ->
            for (message in queued) downstream.deliverMessage(message.path, message.body)
        }
        downstream.deliverStatus(linkState, linkPeer, linkReason)
    }

    @Synchronized
    fun unregister(appId: String) {
        clients.remove(appId)
        inboundStreams.entries.removeAll { it.value == appId }
    }

    @Synchronized
    fun isRegistered(appId: String): Boolean = clients.containsKey(appId)

    // -- Local (client -> peer) ---------------------------------------------

    @Synchronized
    fun onLocalMessage(
        appId: String,
        path: String,
        body: ByteArray,
        requireAck: Boolean,
    ): Boolean {
        if (!ConduitProtocol.owns(appId, path)) return false
        bump(appId) { it.copy(messagesOut = it.messagesOut + 1) }
        return upstream.sendMessage(path, body, requireAck)
    }

    @Synchronized
    fun onLocalData(
        appId: String,
        path: String,
        body: ByteArray,
    ): Boolean {
        if (!ConduitProtocol.owns(appId, path)) return false
        dataCache[appId to path] = body
        bump(appId) { it.copy(dataOut = it.dataOut + 1) }
        return upstream.putData(path, body)
    }

    /** Buffer an outbound stream; forwarded whole to the peer on close (Stage A). */
    @Synchronized
    fun onLocalStreamOpen(
        appId: String,
        streamId: Long,
        path: String,
        header: StreamHeader,
    ): Boolean {
        if (!ConduitProtocol.owns(appId, path)) return false
        outboundStreams[streamId] = appId to mutableListOf()
        outboundHeaders[streamId] = path to header
        return true
    }

    @Synchronized
    fun onLocalStreamChunk(
        streamId: Long,
        body: ByteArray,
    ) {
        outboundStreams[streamId]?.second?.add(body)
    }

    @Synchronized
    fun onLocalStreamClose(streamId: Long): Boolean {
        val (appId, chunks) = outboundStreams.remove(streamId) ?: return false
        val (path, header) = outboundHeaders.remove(streamId) ?: return false
        bump(appId) { it.copy(streamsOut = it.streamsOut + 1) }
        return upstream.sendStream(path, header, chunks)
    }

    // -- Peer (WearLinkNode -> local clients) --------------------------------

    @Synchronized
    fun onPeerMessage(
        path: String,
        body: ByteArray,
    ) {
        val appId = ConduitProtocol.routeKey(path)
        if (appId.isEmpty()) return
        bump(appId) { it.copy(messagesIn = it.messagesIn + 1) }
        val client = clients[appId]
        if (client != null) {
            client.deliverMessage(path, body)
        } else if (OpenOnPhoneContract.isOpenRequest(path, body)) {
            // An open-on-phone request is a momentary ask, not sync data:
            // the conduit host wakes the target app with a manifest
            // broadcast instead (see OpenOnPhoneContract). Queueing it here
            // would launch the app stale on some later registration, long
            // after the wearer tapped the button.
            bump(appId) { it.copy(queuedDropped = it.queuedDropped + 1) }
        } else {
            enqueue(appId, QueuedMessage(path, body))
        }
    }

    @Synchronized
    fun onPeerData(
        path: String,
        body: ByteArray,
    ) {
        val appId = ConduitProtocol.routeKey(path)
        if (appId.isEmpty()) return
        dataCache[appId to path] = body
        bump(appId) { it.copy(dataIn = it.dataIn + 1) }
        clients[appId]?.deliverData(path, body)
    }

    @Synchronized
    fun onPeerStreamOpen(
        streamId: Long,
        path: String,
        header: StreamHeader,
    ): Boolean {
        val appId = ConduitProtocol.routeKey(path)
        if (appId.isEmpty()) return false
        val client = clients[appId] ?: return false
        if (!client.deliverStreamOpen(streamId, path, header)) return false
        inboundStreams[streamId] = appId
        bump(appId) { it.copy(streamsIn = it.streamsIn + 1) }
        return true
    }

    @Synchronized
    fun onPeerStreamChunk(
        streamId: Long,
        body: ByteArray,
    ) {
        val appId = inboundStreams[streamId] ?: return
        clients[appId]?.deliverStreamChunk(streamId, body)
    }

    @Synchronized
    fun onPeerStreamClose(
        streamId: Long,
        verified: Boolean,
    ) {
        val appId = inboundStreams.remove(streamId) ?: return
        clients[appId]?.deliverStreamClose(streamId, verified)
    }

    // -- Status ---------------------------------------------------------------

    @Synchronized
    fun setLinkStatus(
        state: String,
        peerLabel: String? = null,
        reason: String? = null,
    ) {
        linkState = state
        linkPeer = peerLabel
        linkReason = reason
        // Fan out over a snapshot: delivering may reenter the router and
        // unregister (the host drops a client whose Messenger send fails),
        // which would otherwise mutate clients mid-iteration (CME).
        for (client in clients.values.toList()) client.deliverStatus(state, peerLabel, reason)
    }

    @Synchronized
    fun linkStatus(): Triple<String, String?, String?> = Triple(linkState, linkPeer, linkReason)

    private fun enqueue(
        appId: String,
        message: QueuedMessage,
    ) {
        val queue = queues.getOrPut(appId) { ArrayDeque() }
        queue.addLast(message)
        while (queue.size > maxQueuedPerApp) {
            queue.removeFirst()
            bump(appId) { it.copy(queuedDropped = it.queuedDropped + 1) }
        }
    }

    private fun bump(
        appId: String,
        update: (ConduitCounters) -> ConduitCounters,
    ) {
        counters[appId] = update(counters[appId] ?: ConduitCounters())
    }
}
