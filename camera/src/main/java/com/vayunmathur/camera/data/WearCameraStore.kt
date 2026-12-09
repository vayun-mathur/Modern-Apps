package com.vayunmathur.camera.data

import com.vayunmathur.library.wearlink.camera.PreviewFrame
import com.vayunmathur.library.wearlink.camera.WearCameraState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The watch's mirrored camera truth: the phone's last published
 * [WearCameraState], the newest preview frame and the last-capture
 * thumbnail. Deliberately in-memory only — unlike notes, nothing here is
 * usable without the phone (the watch has no camera), so there is no
 * offline copy to persist and no fake local state to show. A cold start
 * honestly shows "no phone nearby" until the link publishes again.
 */
class WearCameraStore(private val nowMillis: () -> Long = System::currentTimeMillis) {

    private val _linkConnected = MutableStateFlow(false)
    val linkConnected: StateFlow<Boolean> = _linkConnected.asStateFlow()

    private val _state = MutableStateFlow(WearCameraState())
    val state: StateFlow<WearCameraState> = _state.asStateFlow()

    private val _previewJpeg = MutableStateFlow<ByteArray?>(null)
    /** Newest preview JPEG (decode for display); stale sequences are dropped. */
    val previewJpeg: StateFlow<ByteArray?> = _previewJpeg.asStateFlow()

    private val _previewRotation = MutableStateFlow(0)
    val previewRotation: StateFlow<Int> = _previewRotation.asStateFlow()

    private val _lastPreviewFrameAtMillis = MutableStateFlow<Long?>(null)
    /** Clock time of the newest accepted preview frame; null while none is held. */
    val lastPreviewFrameAtMillis: StateFlow<Long?> = _lastPreviewFrameAtMillis.asStateFlow()

    private val _awaitingPreviewSinceMillis = MutableStateFlow<Long?>(null)

    /**
     * Clock time the watch started waiting for the first frame of the
     * current open-phone session; null once a frame is held or the phone
     * is closed/unlinked. Republication of the same state never restarts
     * it, so a stale `phoneOpen` replay times out instead of waiting
     * forever (see `wearWatchScreen`).
     */
    val awaitingPreviewSinceMillis: StateFlow<Long?> = _awaitingPreviewSinceMillis.asStateFlow()

    private val _thumbnailJpeg = MutableStateFlow<ByteArray?>(null)
    val thumbnailJpeg: StateFlow<ByteArray?> = _thumbnailJpeg.asStateFlow()

    private val lock = Any()
    private var lastPreviewSequence = -1L
    private var lastPreviewTimestampMillis = 0L

    @Volatile
    var droppedStaleFrames: Long = 0L
        private set

    fun setLinkConnected(connected: Boolean) = synchronized(lock) {
        val wasConnected = _linkConnected.value
        _linkConnected.value = connected
        if (!connected) {
            // Link down: no fake viewfinder. The last mirrored state stays
            // for context, but the live frame is gone.
            clearLivePreviewLocked()
            _awaitingPreviewSinceMillis.value = null
            lastPreviewSequence = -1L
            lastPreviewTimestampMillis = 0L
        } else if (!wasConnected && _state.value.phoneOpen && _previewJpeg.value == null) {
            // (Re)connected with the phone already open (the conduit
            // replays `/camera/state` on registration): a fresh window
            // for the stream — re-requested by the UI — to deliver.
            _awaitingPreviewSinceMillis.value = nowMillis()
        }
    }

    /** Refreshes the first-frame wait window when the watch UI returns to STARTED. */
    fun refreshAwaitingOnResume() = synchronized(lock) {
        if (_linkConnected.value && _state.value.phoneOpen && _previewJpeg.value == null) {
            _awaitingPreviewSinceMillis.value = nowMillis()
        }
    }

    /** Refreshes the wait window when the user taps "Open in phone" while state already says open. */
    fun onOpenOnPhoneRequested() = synchronized(lock) {
        if (_linkConnected.value && _state.value.phoneOpen && _previewJpeg.value == null) {
            _awaitingPreviewSinceMillis.value = nowMillis()
        }
    }

    /** Applies a mirrored phone state (state mirroring is replace, never merge). */
    fun applyState(state: WearCameraState) = synchronized(lock) {
        _state.value = state
        if (!state.phoneOpen) {
            _awaitingPreviewSinceMillis.value = null
        } else if (_previewJpeg.value == null && _awaitingPreviewSinceMillis.value == null) {
            // First sight of the open phone with no frame yet: start the
            // wait window. Later republications leave it untouched.
            _awaitingPreviewSinceMillis.value = nowMillis()
        }
        if (!state.previewStreaming) {
            // The phone says it is not streaming: the last frame is stale,
            // not live, so it must not sit in the viewfinder. The sequence
            // guard is kept — a late frame from the stopped stream (or a
            // replay of the frame just cleared) must not resurrect it;
            // the phone's sequence only moves forward within a session.
            clearLivePreviewLocked()
            if (state.phoneOpen && _awaitingPreviewSinceMillis.value == null) {
                _awaitingPreviewSinceMillis.value = nowMillis()
            }
        }
    }

    private fun clearLivePreviewLocked() {
        _previewJpeg.value = null
        _previewRotation.value = 0
        _lastPreviewFrameAtMillis.value = null
    }

    /** Applies one preview frame body; returns false when malformed or stale. */
    fun applyPreviewFrame(body: ByteArray): Boolean {
        val decoded = PreviewFrame.decode(body) ?: return false
        return synchronized(lock) {
            // Accept the first frame unconditionally (a phone up >24.85 days has
            // bit 31 set in its 32-bit monotonic timestamp, so comparing against 0
            // would falsely look negative). Thereafter use signed wrap-aware
            // 32-bit arithmetic so rollover at 2^32 ms (~49.7 days) keeps flowing.
            val accepted = if (lastPreviewSequence < 0L) {
                true
            } else {
                val forward =
                    decoded.sequence > lastPreviewSequence &&
                        isTimestampAtOrAfter32(decoded.timestampMillis, lastPreviewTimestampMillis)
                val restarted =
                    decoded.sequence < lastPreviewSequence &&
                        isTimestampAfter32(decoded.timestampMillis, lastPreviewTimestampMillis)
                forward || restarted
            }
            if (!accepted) {
                droppedStaleFrames++
                return@synchronized false
            }
            lastPreviewSequence = decoded.sequence
            lastPreviewTimestampMillis = decoded.timestampMillis
            _previewRotation.value = decoded.rotationDegrees
            _previewJpeg.value = decoded.jpeg
            _lastPreviewFrameAtMillis.value = nowMillis()
            _awaitingPreviewSinceMillis.value = null
            true
        }
    }

    fun applyThumbnail(jpeg: ByteArray) = synchronized(lock) {
        if (jpeg.isNotEmpty()) _thumbnailJpeg.value = jpeg
    }

    companion object {
        @Volatile
        private var instance: WearCameraStore? = null

        /** Wrap-aware 32-bit timestamp comparison: true when [candidate] >= [baseline] mod 2^32. */
        internal fun isTimestampAtOrAfter32(candidate: Long, baseline: Long): Boolean =
            (candidate - baseline).toInt() >= 0

        /** Wrap-aware 32-bit timestamp comparison: true when [candidate] > [baseline] mod 2^32. */
        internal fun isTimestampAfter32(candidate: Long, baseline: Long): Boolean =
            (candidate - baseline).toInt() > 0

        /** The process-wide store (bridge and UI must agree on one). */
        fun get(): WearCameraStore = instance ?: synchronized(this) {
            instance ?: WearCameraStore().also { instance = it }
        }
    }
}
