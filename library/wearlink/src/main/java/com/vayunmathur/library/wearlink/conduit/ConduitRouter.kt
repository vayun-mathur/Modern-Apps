package com.vayunmathur.library.wearlink.conduit

import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.StreamHeader
import com.vayunmathur.library.wearlink.WearLinkProtocol
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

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

    /**
     * Forward an outbound stream already spooled to [file]. Implementations
     * take ownership of [file] and delete it when done.
     */
    fun sendStreamFile(
        path: String,
        header: StreamHeader,
        file: File,
    ): Boolean =
        try {
            sendStream(path, header, listOf(file.readBytes()))
        } finally {
            file.delete()
        }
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
 * Holds: registrations by appId; a size-capped latest-wins data cache per
 * (appId, path), replayed to a client when it registers; a bounded
 * per-appId queue of messages that arrived for an app with no live
 * delivery (flushed on register only as each delivery succeeds, oldest
 * dropped past the bound); inbound and outbound stream routing (outbound
 * keyed by `(appId, streamId)` and spooled to disk when [streamSpoolDir]
 * is supplied); and link-status fan-out to every registered client.
 * Outbound traffic whose route key does not match the sending
 * registration is refused, so one app cannot speak for another.
 * All methods are synchronized; iterations that call sinks run over
 * snapshots so a sink may safely reenter.
 */
class ConduitRouter(
    private val maxQueuedPerApp: Int = DEFAULT_MAX_QUEUED_PER_APP,
    private val upstream: ConduitUpstream,
    private val maxDataItems: Int = ConduitDataStore.DEFAULT_MAX_ITEMS,
    private val maxDataBytes: Long = ConduitDataStore.DEFAULT_MAX_TOTAL_BYTES,
    private val streamSpoolDir: File? = null,
) {
    companion object {
        const val DEFAULT_MAX_QUEUED_PER_APP = 32
        const val MAX_OUTBOUND_STREAMS_PER_APP = 8
    }

    private data class QueuedMessage(
        val path: String,
        val body: ByteArray,
    )

    private data class StreamKey(
        val appId: String,
        val streamId: Long,
    )

    private class OutboundStream(
        val path: String,
        val header: StreamHeader,
        val spoolFile: File?,
        val output: OutputStream?,
        val memoryChunks: MutableList<ByteArray>?,
        var bytesWritten: Long = 0L,
    ) {
        fun write(chunk: ByteArray): Boolean {
            val size = chunk.size.toLong()
            if (size > WearLinkProtocol.MAX_STREAM_BYTES - bytesWritten || size > header.totalSize - bytesWritten) {
                return false
            }
            if (output != null) {
                return try {
                    output.write(chunk)
                    bytesWritten += size
                    true
                } catch (expected: IOException) {
                    runCatching { Log.debug("ConduitRouter", "Outbound stream spool write failed for $path", expected) }
                    false
                }
            }
            memoryChunks?.add(chunk)
            bytesWritten += size
            return true
        }

        fun closeForSend(): Boolean =
            try {
                output?.flush()
                output?.close()
                true
            } catch (expected: IOException) {
                runCatching { Log.debug("ConduitRouter", "Outbound stream spool close failed for $path", expected) }
                abort()
                false
            }

        fun abort() {
            runCatching { output?.close() }
            runCatching { spoolFile?.delete() }
            memoryChunks?.clear()
        }
    }

    private val clients = mutableMapOf<String, ConduitDownstream>()
    private val packages = mutableMapOf<String, String>()
    private val dataCache = LinkedHashMap<Pair<String, String>, ByteArray>()
    private var dataCacheBytes: Long = 0L
    private val queues = mutableMapOf<String, ArrayDeque<QueuedMessage>>()
    private val inboundStreams = mutableMapOf<Long, String>()
    private val outboundStreams = mutableMapOf<StreamKey, OutboundStream>()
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

    /** Seed the cache from a persistent store at host start without overwriting fresher live items. */
    @Synchronized
    fun restoreCachedData(items: Map<Pair<String, String>, ByteArray>) {
        for ((key, body) in items) {
            if (key !in dataCache) {
                putDataCache(key, body)
            }
        }
    }

    @Synchronized
    fun cachedDataCount(): Int = dataCache.size

    @Synchronized
    internal fun activeOutboundStreamCount(): Int = outboundStreams.size

    /**
     * Register [appId]; replays its cached data and queued messages, then
     * current status. If a replay delivery fails (returns false) or the
     * registration is superseded mid-replay, replay aborts immediately and
     * undelivered queued messages remain intact for the next registration.
     */
    @Synchronized
    fun register(
        appId: String,
        downstream: ConduitDownstream,
        callerPackage: String? = null,
    ) {
        if (appId.isEmpty()) return
        val previous = clients.put(appId, downstream)
        if (previous != null && previous !== downstream) {
            abortStreamsForApp(appId)
        }
        if (!callerPackage.isNullOrEmpty()) packages[appId] = callerPackage
        counters.putIfAbsent(appId, ConduitCounters())
        // Replay a snapshot: delivering may reenter the router (e.g. the
        // downstream publishing its own data), which mutates dataCache.
        val dataSnapshot = dataCache.filterKeys { it.first == appId }.entries.toList()
        for ((key, body) in dataSnapshot) {
            if (clients[appId] !== downstream) return
            if (!downstream.deliverData(key.second, body)) return
        }
        while (clients[appId] === downstream) {
            val queue = queues[appId] ?: break
            val message = queue.firstOrNull() ?: break
            if (!downstream.deliverMessage(message.path, message.body)) return
            if (queue.firstOrNull() === message) {
                queue.removeFirst()
            } else {
                queue.remove(message)
            }
            if (queue.isEmpty()) queues.remove(appId)
        }
        if (clients[appId] === downstream) {
            downstream.deliverStatus(linkState, linkPeer, linkReason)
        }
    }

    /**
     * Unregister [appId]. When [expectedDownstream] is non-null, only drops
     * the registration if the currently registered downstream is the same
     * instance, preventing a stale binder from tearing down a newer live
     * registration. Also aborts any in-flight outbound streams for [appId].
     */
    @Synchronized
    fun unregister(
        appId: String,
        expectedDownstream: ConduitDownstream? = null,
    ): Boolean {
        if (expectedDownstream != null && clients[appId] !== expectedDownstream) return false
        val removed = clients.remove(appId)
        abortStreamsForApp(appId)
        return removed != null
    }

    private fun abortStreamsForApp(appId: String) {
        inboundStreams.entries.removeAll { it.value == appId }
        val iter = outboundStreams.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.key.appId == appId) {
                entry.value.abort()
                iter.remove()
            }
        }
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
        if (body.size > WearLinkProtocol.MAX_DATA_ITEM_BYTES) return false
        putDataCache(appId to path, body)
        bump(appId) { it.copy(dataOut = it.dataOut + 1) }
        return upstream.putData(path, body)
    }

    /**
     * Forward an outbound stream already written to [file] (e.g. streamed over
     * a `ParcelFileDescriptor` pipe). Rejects paths not owned by [appId] and
     * deletes [file] on rejection.
     */
    @Synchronized
    fun onLocalStreamFile(
        appId: String,
        path: String,
        header: StreamHeader,
        file: File,
    ): Boolean {
        if (!ConduitProtocol.owns(appId, path)) {
            runCatching { file.delete() }
            return false
        }
        bump(appId) { it.copy(streamsOut = it.streamsOut + 1) }
        return upstream.sendStreamFile(path, header, file)
    }

    /**
     * Open a chunked outbound stream keyed by `(appId, streamId)`. Spools
     * directly to disk when [streamSpoolDir] is configured so large APKs
     * never accumulate in RAM.
     */
    @Synchronized
    fun onLocalStreamOpen(
        appId: String,
        streamId: Long,
        path: String,
        header: StreamHeader,
    ): Boolean {
        if (!ConduitProtocol.owns(appId, path)) return false
        if (header.totalSize < 0L || header.totalSize > WearLinkProtocol.MAX_STREAM_BYTES) return false
        val key = StreamKey(appId, streamId)
        outboundStreams.remove(key)?.abort()
        val openForApp = outboundStreams.keys.count { it.appId == appId }
        if (openForApp >= MAX_OUTBOUND_STREAMS_PER_APP) return false
        val stream =
            if (streamSpoolDir != null) {
                var file: File? = null
                try {
                    streamSpoolDir.mkdirs()
                    file = File.createTempFile("conduit-out-$appId-", ".bin", streamSpoolDir)
                    val out = BufferedOutputStream(FileOutputStream(file))
                    OutboundStream(path, header, file, out, null)
                } catch (expected: IOException) {
                    runCatching {
                        Log.debug("ConduitRouter", "Failed to create outbound stream spool for $path", expected)
                    }
                    runCatching { file?.delete() }
                    return false
                }
            } else {
                OutboundStream(path, header, null, null, mutableListOf())
            }
        outboundStreams[key] = stream
        return true
    }

    @Synchronized
    fun onLocalStreamChunk(
        appId: String,
        streamId: Long,
        body: ByteArray,
    ): Boolean {
        val key = StreamKey(appId, streamId)
        val stream = outboundStreams[key] ?: return false
        if (!stream.write(body)) {
            outboundStreams.remove(key)?.abort()
            return false
        }
        return true
    }

    @Synchronized
    fun onLocalStreamClose(
        appId: String,
        streamId: Long,
    ): Boolean {
        val key = StreamKey(appId, streamId)
        val stream = outboundStreams.remove(key) ?: return false
        if (stream.bytesWritten != stream.header.totalSize) {
            stream.abort()
            return false
        }
        if (!stream.closeForSend()) return false
        bump(appId) { it.copy(streamsOut = it.streamsOut + 1) }
        val file = stream.spoolFile
        return if (file != null) {
            upstream.sendStreamFile(stream.path, stream.header, file)
        } else {
            upstream.sendStream(stream.path, stream.header, stream.memoryChunks.orEmpty())
        }
    }

    // -- Peer (WearLinkNode -> local clients) --------------------------------

    /**
     * Route an inbound peer message. Returns true if delivered to a live
     * registered client; false when no client was registered or delivery
     * failed (non-open messages are queued for the next registration; open
     * requests are never queued so the host can wake the app via broadcast).
     */
    @Synchronized
    fun onPeerMessage(
        path: String,
        body: ByteArray,
    ): Boolean {
        val appId = ConduitProtocol.routeKey(path)
        if (appId.isEmpty()) return false
        bump(appId) { it.copy(messagesIn = it.messagesIn + 1) }
        val client = clients[appId]
        if (client != null && client.deliverMessage(path, body)) {
            return true
        }
        if (OpenOnPhoneContract.isOpenRequest(path, body)) {
            // An open-on-phone request is a momentary ask, not sync data:
            // the conduit host wakes the target app with a manifest
            // broadcast instead (see OpenOnPhoneContract). Queueing it here
            // would launch the app stale on some later registration, long
            // after the wearer tapped the button.
            bump(appId) { it.copy(queuedDropped = it.queuedDropped + 1) }
        } else {
            enqueue(appId, QueuedMessage(path, body))
        }
        return false
    }

    @Synchronized
    fun onPeerData(
        path: String,
        body: ByteArray,
    ) {
        val appId = ConduitProtocol.routeKey(path)
        if (appId.isEmpty()) return
        putDataCache(appId to path, body)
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
    ): Boolean {
        val appId = inboundStreams[streamId] ?: return false
        val client = clients[appId]
        if (client == null || !client.deliverStreamChunk(streamId, body)) {
            inboundStreams.remove(streamId)
            if (client != null && clients[appId] === client) {
                client.deliverStreamClose(streamId, verified = false)
            }
            return false
        }
        return true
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

    private fun putDataCache(
        key: Pair<String, String>,
        body: ByteArray,
    ) {
        if (maxDataItems <= 0 || body.size.toLong() > maxDataBytes) return
        dataCache.remove(key)?.let { previous ->
            dataCacheBytes -= previous.size.toLong()
        }
        dataCache[key] = body
        dataCacheBytes += body.size.toLong()
        val iter = dataCache.entries.iterator()
        while (iter.hasNext() && (dataCache.size > maxDataItems || dataCacheBytes > maxDataBytes)) {
            val oldest = iter.next()
            if (oldest.key == key) break
            dataCacheBytes -= oldest.value.size.toLong()
            iter.remove()
        }
    }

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
