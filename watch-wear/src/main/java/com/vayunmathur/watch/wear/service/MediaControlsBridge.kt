package com.vayunmathur.watch.wear.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.mediacontrols.MediaArtworkPayload
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlOp
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpQueue
import com.vayunmathur.library.wearlink.mediacontrols.WearMediaControlsProtocol
import com.vayunmathur.library.wearlink.mediacontrols.decodeMediaArtwork
import com.vayunmathur.watch.wear.domain.MediaSurfaceKey
import com.vayunmathur.watch.wear.domain.boxBlurArgb
import com.vayunmathur.watch.wear.domain.computeBackdropBlurRadius
import com.vayunmathur.watch.wear.domain.toMediaSurfaceKey
import com.vayunmathur.watch.wear.platform.MediaControlsNotifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/**
 * Pure state tracker handling the ConduitRouter registration order:
 * `ConduitRouter.register()` replays cached `MSG_ON_DATA` *before* delivering
 * the current `MSG_ON_STATUS`. When the bridge registers while the link is
 * already `Connected`, stashing the initial state and artwork replays (while
 * still `Stopped`) prevents discarding live media state, while still ensuring
 * stale data is never surfaced when the following status turns out to be offline.
 */
internal class MediaBridgeStateTracker {
    private var linkState: WearLinkState = WearLinkState.Stopped
    private var pendingReplay: MediaControlsState? = null
    private var hasPendingArtworkReplay = false
    private var pendingArtworkReplay: MediaArtworkPayload? = null
    private var current: MediaControlsState = MediaControlsState()
    private var currentArtwork: MediaArtworkPayload? = null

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
                currentArtwork = null
                current
            }
        }

    /** Process an inbound artwork payload (or null when cleared); returns true if live artwork should update. */
    @Synchronized
    fun onArtwork(payload: MediaArtworkPayload?): Boolean =
        when (linkState) {
            is WearLinkState.Connected -> {
                hasPendingArtworkReplay = false
                pendingArtworkReplay = null
                currentArtwork = payload
                true
            }
            WearLinkState.Stopped -> {
                hasPendingArtworkReplay = true
                pendingArtworkReplay = payload
                false
            }
            else -> {
                hasPendingArtworkReplay = false
                pendingArtworkReplay = null
                currentArtwork = null
                true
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
            if (!wasConnected && hasPendingArtworkReplay) {
                currentArtwork = pendingArtworkReplay
            }
            hasPendingArtworkReplay = false
            pendingArtworkReplay = null
            if (!wasConnected && replayed != null) {
                current = replayed
                return current
            }
            return null
        }
        pendingReplay = null
        hasPendingArtworkReplay = false
        pendingArtworkReplay = null
        current = MediaControlsState()
        currentArtwork = null
        return current
    }

    /** Returns the active session's matching artwork payload, or null when absent, mismatched, or offline. */
    @Synchronized
    fun activeArtworkPayload(): MediaArtworkPayload? {
        if (linkState !is WearLinkState.Connected) return null
        val active = current.active ?: return null
        if (active.artworkHash.isEmpty()) return null
        val artwork = currentArtwork ?: return null
        if (artwork.sessionId != active.id || artwork.artworkHash != active.artworkHash) return null
        return artwork
    }
}

/**
 * Watch half of media controls: receives phone session snapshots and blurred-backdrop
 * album artwork over the conduit (appId `mediacontrols`), keeps the ongoing notification
 * live, and sends transport ops back to the phone bridge.
 *
 * Ops tapped before the conduit client is bound or the peer link is
 * Connected are queued in [pendingOps] and flushed on (re)connect
 * instead of being dropped: the notification-action receiver starts
 * this bridge and sends in the same call, which is exactly that cold
 * race, and the activity sends as soon as it is tapped.
 */
object MediaControlsBridge {
    private const val TAG = "MediaControlsBridge"
    private var scope: CoroutineScope = newScope()
    private var decodeScope: CoroutineScope = newDecodeScope()
    private val _state = MutableStateFlow(MediaControlsState())
    val state: StateFlow<MediaControlsState> = _state.asStateFlow()

    private val _artwork = MutableStateFlow<Bitmap?>(null)
    val artwork: StateFlow<Bitmap?> = _artwork.asStateFlow()

    private val stateTracker = MediaBridgeStateTracker()
    private val pendingOps = MediaOpQueue()
    private val flushGeneration = MutableStateFlow(0L)

    @Volatile private var node: WearLinkClientNode? = null

    @Volatile private var observingLink = false

    @Volatile private var flushing = false

    @Volatile private var appContext: Context? = null

    private var artworkDecodeJob: Job? = null
    private var desiredArtworkKey: Pair<String, String>? = null
    private var decodedArtworkKey: Pair<String, String>? = null
    private var hasPushedComplication = false
    private var lastComplicationKey: MediaSurfaceKey? = null

    private val listener =
        object : WearLinkListener {
            override fun onData(
                path: String,
                body: ByteArray,
            ) {
                when (path) {
                    WearMediaControlsProtocol.STATE_PATH -> handleStateData(body)
                    WearMediaControlsProtocol.ARTWORK_PATH -> handleArtworkData(body)
                }
            }
        }

    private fun handleStateData(body: ByteArray) {
        val decoded =
            try {
                WearMediaControlsProtocol.json.decodeFromString<MediaControlsState>(body.decodeToString())
            } catch (e: SerializationException) {
                Log.status(TAG, "Ignoring malformed media state payload (${body.size} bytes)", e)
                return
            } catch (e: IllegalArgumentException) {
                Log.status(TAG, "Ignoring invalid media state payload (${body.size} bytes)", e)
                return
            }
        stateTracker.onData(decoded)?.let { applyState(it) }
    }

    private fun handleArtworkData(body: ByteArray) {
        val payload = decodeMediaArtwork(body)
        if (stateTracker.onArtwork(payload)) {
            reconcileArtwork()
        }
    }

    fun start(context: Context) {
        val applicationContext = context.applicationContext
        val client =
            synchronized(this) {
                appContext = applicationContext
                if (!scope.isActive) {
                    scope = newScope()
                }
                if (!decodeScope.isActive) {
                    decodeScope = newDecodeScope()
                }
                node ?: WearLinkClientNode(applicationContext, WearMediaControlsProtocol.APP_ID, listener)
                    .also { node = it }
            }
        // No-op while bound, retries a failed first bind (see the
        // phone bridge): a dead node kept forever never registers
        // mediacontrols, so snapshots are never delivered to it.
        client.start()
        observeLink(client)
    }

    /** Release the conduit binding and cancel active observer/flush/decode coroutines. */
    fun stop() {
        val clientToStop: WearLinkClientNode?
        val scopeToCancel: CoroutineScope
        val decodeScopeToCancel: CoroutineScope
        synchronized(this) {
            clientToStop = node
            node = null
            observingLink = false
            flushing = false
            artworkDecodeJob?.cancel()
            artworkDecodeJob = null
            desiredArtworkKey = null
            decodedArtworkKey = null
            hasPushedComplication = false
            lastComplicationKey = null
            scopeToCancel = scope
            scope = newScope()
            decodeScopeToCancel = decodeScope
            decodeScope = newDecodeScope()
        }
        MediaControlsNotifier.reset()
        _artwork.value = null
        scopeToCancel.cancel()
        decodeScopeToCancel.cancel()
        clientToStop?.stop()
        flushGeneration.update { it + 1L }
    }

    private fun applyState(next: MediaControlsState) {
        _state.value = next
        val context = appContext
        if (context != null) {
            MediaControlsNotifier.update(context, next)
            requestComplicationUpdateIfChanged(context, next)
        }
        reconcileArtwork()
    }

    private fun requestComplicationUpdateIfChanged(
        context: Context,
        next: MediaControlsState,
    ) {
        val nextKey = next.toMediaSurfaceKey()
        val shouldRequest =
            synchronized(this) {
                if (hasPushedComplication && lastComplicationKey == nextKey) {
                    false
                } else {
                    hasPushedComplication = true
                    lastComplicationKey = nextKey
                    true
                }
            }
        if (shouldRequest) {
            MediaComplicationService.requestUpdateAll(context)
        }
    }

    private fun reconcileArtwork() {
        val payload = stateTracker.activeArtworkPayload()
        if (payload == null) {
            synchronized(this) {
                artworkDecodeJob?.cancel()
                artworkDecodeJob = null
                desiredArtworkKey = null
                decodedArtworkKey = null
            }
            _artwork.value = null
            return
        }
        val targetKey = payload.sessionId to payload.artworkHash
        val activeDecodeScope =
            synchronized(this) {
                if (desiredArtworkKey == targetKey && (decodedArtworkKey == targetKey || artworkDecodeJob?.isActive == true)) {
                    return
                }
                desiredArtworkKey = targetKey
                artworkDecodeJob?.cancel()
                if (!decodeScope.isActive) {
                    decodeScope = newDecodeScope()
                }
                decodeScope
            }
        val jpegCopy = payload.jpegBytes.copyOf()
        val job =
            activeDecodeScope.launch {
                val blurred = decodeAndBlurArtwork(jpegCopy)
                val shouldApply =
                    synchronized(this@MediaControlsBridge) {
                        if (desiredArtworkKey == targetKey) {
                            decodedArtworkKey = if (blurred != null) targetKey else null
                            true
                        } else {
                            false
                        }
                    }
                if (shouldApply) {
                    _artwork.value = blurred
                } else if (blurred != null && !blurred.isRecycled) {
                    blurred.recycle()
                }
            }
        synchronized(this) {
            if (desiredArtworkKey == targetKey) {
                artworkDecodeJob = job
            } else {
                job.cancel()
            }
        }
    }

    private fun observeLink(client: WearLinkClientNode) {
        val activeScope =
            synchronized(this) {
                if (observingLink) return
                observingLink = true
                if (!scope.isActive) {
                    scope = newScope()
                }
                scope
            }
        activeScope.launch {
            var wasConnected = false
            client.state.collect { linkState ->
                val nextState = stateTracker.onLinkState(linkState)
                if (nextState != null) {
                    applyState(nextState)
                } else {
                    reconcileArtwork()
                }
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
        val activeScope =
            synchronized(this) {
                if (flushing) return
                flushing = true
                if (!scope.isActive) {
                    scope = newScope()
                }
                scope
            }
        activeScope.launch {
            var hadFailure = false
            try {
                val client = node ?: return@launch
                if (!client.isConnected) return@launch
                hadFailure = drainQueue(client)
            } finally {
                val reschedule =
                    synchronized(this@MediaControlsBridge) {
                        flushing = false
                        !hadFailure && pendingOps.size() > 0 && node?.isConnected == true
                    }
                flushGeneration.update { it + 1L }
                if (reschedule) flushPending()
            }
        }
    }

    private suspend fun drainQueue(client: WearLinkClientNode): Boolean {
        var ops = pendingOps.drain()
        while (ops.isNotEmpty()) {
            val failedAt = sendBatch(client, ops)
            if (failedAt >= 0) {
                requeueFailedTail(ops, failedAt)
                return true
            }
            ops = pendingOps.drain()
        }
        return false
    }

    private suspend fun sendBatch(
        client: WearLinkClientNode,
        ops: List<MediaControlOp>,
    ): Int {
        for ((index, op) in ops.withIndex()) {
            if (!sendSingleOp(client, op)) return index
        }
        return -1
    }

    private suspend fun sendSingleOp(
        client: WearLinkClientNode,
        op: MediaControlOp,
    ): Boolean =
        try {
            client.sendMessage(
                WearMediaControlsProtocol.OP_PATH,
                WearMediaControlsProtocol.json.encodeToString(op).encodeToByteArray(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: SerializationException) {
            Log.status(TAG, "Media op ${op.kind} encoding failed", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "Media op ${op.kind} rejected", e)
            false
        } catch (e: IllegalStateException) {
            Log.status(TAG, "Media op ${op.kind} send failed", e)
            false
        } catch (e: SecurityException) {
            Log.status(TAG, "Media op ${op.kind} send denied", e)
            false
        }

    private fun requeueFailedTail(
        ops: List<MediaControlOp>,
        failedAt: Int,
    ) {
        // Preserve FIFO order: place the failed tail ahead of any newer ops
        // offered concurrently while this batch was in flight.
        synchronized(pendingOps) {
            val newer = pendingOps.drain()
            ops.drop(failedAt).forEach { pendingOps.offer(it) }
            newer.forEach { pendingOps.offer(it) }
        }
    }

    private fun newScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun newDecodeScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}

/** Decodes [jpegBytes] into an ARGB_8888 bitmap capped to <=128 px and applies a smooth multi-pass box blur. */
internal fun decodeAndBlurArtwork(jpegBytes: ByteArray): Bitmap? {
    if (jpegBytes.isEmpty()) return null
    val decodeOpts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
    val decoded =
        runCatching {
            BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, decodeOpts)
        }.getOrNull() ?: return null
    if (decoded.width <= 0 || decoded.height <= 0) {
        decoded.recycle()
        return null
    }
    val maxDim = WearMediaControlsProtocol.MAX_ARTWORK_DIMENSION_PX
    val longest = maxOf(decoded.width, decoded.height)
    val working =
        if (longest > maxDim) {
            val scale = maxDim.toFloat() / longest.toFloat()
            val w = (decoded.width * scale).toInt().coerceIn(1, maxDim)
            val h = (decoded.height * scale).toInt().coerceIn(1, maxDim)
            val scaled = runCatching { Bitmap.createScaledBitmap(decoded, w, h, true) }.getOrNull()
            decoded.recycle()
            scaled ?: return null
        } else {
            decoded
        }
    return try {
        val w = working.width
        val h = working.height
        val pixels = IntArray(w * h)
        working.getPixels(pixels, 0, w, 0, 0, w, h)
        val blurred = boxBlurArgb(pixels, w, h, computeBackdropBlurRadius(w, h))
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(blurred, 0, w, 0, 0, w, h)
        out
    } finally {
        if (!working.isRecycled) {
            working.recycle()
        }
    }
}
