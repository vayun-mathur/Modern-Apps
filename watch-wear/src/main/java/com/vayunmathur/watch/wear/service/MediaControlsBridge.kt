package com.vayunmathur.watch.wear.service

import android.content.Context
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpQueue
import com.vayunmathur.library.wearlink.mediacontrols.WearMediaControlsProtocol
import com.vayunmathur.watch.wear.platform.MediaControlsNotifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/**
 * Pure state tracker handling the ConduitRouter registration order:
 * `ConduitRouter.register()` replays cached `MSG_ON_DATA` *before* delivering
 * the current `MSG_ON_STATUS`. When the bridge registers while the link is
 * already `Connected`, stashing the initial replay (while still `Stopped`)
 * prevents discarding live media state, while still ensuring stale data is
 * never surfaced when the following status turns out to be offline.
 */
internal class MediaBridgeStateTracker {
    private var linkState: WearLinkState = WearLinkState.Stopped
    private var pendingReplay: MediaControlsState? = null
    private var current: MediaControlsState = MediaControlsState()

    /** Process an inbound media snapshot; returns the new state to publish, or null if deferred. */
    @Synchronized
    fun onData(snapshot: MediaControlsState): MediaControlsState? =
        when (linkState) {
            is WearLinkState.Connected -> {
                pendingReplay = null
                current = snapshot
                current
            }
            WearLinkState.Stopped -> {
                pendingReplay = snapshot
                null
            }
            else -> {
                pendingReplay = null
                current = MediaControlsState()
                current
            }
        }

    /** Process a link-state change; returns the new state to publish when changed or promoted. */
    @Synchronized
    fun onLinkState(nextLinkState: WearLinkState): MediaControlsState? {
        val wasConnected = linkState is WearLinkState.Connected
        linkState = nextLinkState
        if (nextLinkState is WearLinkState.Connected) {
            val replayed = pendingReplay
            pendingReplay = null
            if (!wasConnected && replayed != null) {
                current = replayed
                return current
            }
            return null
        }
        pendingReplay = null
        current = MediaControlsState()
        return current
    }
}

/**
 * Watch half of media controls: receives phone session snapshots over
 * the conduit (appId `mediacontrols`), keeps the ongoing notification
 * live, and sends transport ops back to the phone bridge.
 *
 * Ops tapped before the conduit client is bound or the peer link is
 * Connected are queued in [pendingOps] and flushed on (re)connect
 * instead of being dropped: the notification-action receiver starts
 * this bridge and sends in the same call, which is exactly that cold
 * race, and the activity sends as soon as it is tapped.
 */
object MediaControlsBridge {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(MediaControlsState())
    val state: StateFlow<MediaControlsState> = _state.asStateFlow()

    private val stateTracker = MediaBridgeStateTracker()
    private val pendingOps = MediaOpQueue()
    private val flushGeneration = MutableStateFlow(0L)

    @Volatile private var node: WearLinkClientNode? = null
    @Volatile private var observingLink = false
    @Volatile private var flushing = false
    @Volatile private var appContext: Context? = null

    private val listener = object : WearLinkListener {
        override fun onData(path: String, body: ByteArray) {
            if (path != WearMediaControlsProtocol.STATE_PATH) return
            val decoded = runCatching {
                WearMediaControlsProtocol.json.decodeFromString<MediaControlsState>(body.decodeToString())
            }.getOrNull() ?: return
            stateTracker.onData(decoded)?.let { applyState(it) }
        }
    }

    fun start(context: Context) {
        appContext = context.applicationContext
        val client =
            synchronized(this) {
                node ?: WearLinkClientNode(context.applicationContext, WearMediaControlsProtocol.APP_ID, listener)
                    .also { node = it }
            }
        // No-op while bound, retries a failed first bind (see the
        // phone bridge): a dead node kept forever never registers
        // mediacontrols, so snapshots are never delivered to it.
        client.start()
        observeLink(client)
    }

    private fun applyState(next: MediaControlsState) {
        _state.value = next
        appContext?.let { MediaControlsNotifier.update(it, next) }
    }

    private fun observeLink(client: WearLinkClientNode) {
        synchronized(this) {
            if (observingLink) return
            observingLink = true
        }
        scope.launch {
            var wasConnected = false
            client.state.collect { linkState ->
                stateTracker.onLinkState(linkState)?.let { applyState(it) }
                val connected = linkState is WearLinkState.Connected
                if (connected && !wasConnected) {
                    flushPending()
                }
                wasConnected = connected
            }
        }
    }

    fun sendOp(op: MediaControlOp) {
        // Queue first, then drain: a tap that arrives before the client
        // is bound or the link is Connected stays in order behind any
        // op already waiting instead of being dropped or overtaking it.
        pendingOps.offer(op)
        flushPending()
    }

    /** Enqueue [op] and suspend until the pending queue drains (caller bounds with a timeout). */
    suspend fun sendOpAndFlush(op: MediaControlOp) {
        sendOp(op)
        if (pendingOps.size() == 0 && !flushing) return
        flushGeneration.first { pendingOps.size() == 0 && !flushing }
    }

    /** Send every queued op in order; ops that fail again stay queued at the head for the next connect. */
    private fun flushPending() {
        synchronized(this) {
            if (flushing) return
            flushing = true
        }
        scope.launch {
            var hadFailure = false
            try {
                val client = node ?: return@launch
                if (!client.isConnected) return@launch
                while (true) {
                    val ops = pendingOps.drain()
                    if (ops.isEmpty()) break
                    var failedAt = -1
                    for ((index, op) in ops.withIndex()) {
                        val sent =
                            try {
                                client.sendMessage(
                                    WearMediaControlsProtocol.OP_PATH,
                                    WearMediaControlsProtocol.json.encodeToString(op).encodeToByteArray(),
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                false
                            }
                        if (!sent) {
                            failedAt = index
                            break
                        }
                    }
                    if (failedAt >= 0) {
                        hadFailure = true
                        // Preserve FIFO order: place the failed tail ahead of any newer ops
                        // offered concurrently while this batch was in flight.
                        synchronized(pendingOps) {
                            val newer = pendingOps.drain()
                            ops.drop(failedAt).forEach { pendingOps.offer(it) }
                            newer.forEach { pendingOps.offer(it) }
                        }
                        break
                    }
                }
            } finally {
                val reschedule = synchronized(this@MediaControlsBridge) {
                    flushing = false
                    !hadFailure && pendingOps.size() > 0 && node?.isConnected == true
                }
                flushGeneration.update { it + 1L }
                if (reschedule) flushPending()
            }
        }
    }
}
