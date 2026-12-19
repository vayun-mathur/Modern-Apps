package com.vayunmathur.camera.platform

import android.content.Context
import android.graphics.Bitmap
import android.hardware.camera2.CameraMetadata
import android.os.SystemClock
import com.vayunmathur.camera.MainActivity
import com.vayunmathur.camera.data.setFlashMode
import com.vayunmathur.camera.data.setTimerDuration
import com.vayunmathur.camera.data.toggleTorch
import com.vayunmathur.camera.domain.AdaptivePreviewRate
import com.vayunmathur.camera.domain.LatestOnlySlot
import com.vayunmathur.camera.domain.PreviewFrameProcessor
import com.vayunmathur.camera.domain.PreviewJpegEncoder
import com.vayunmathur.camera.domain.Yuv420ToArgb
import com.vayunmathur.camera.domain.previewDimensions
import com.vayunmathur.camera.domain.wearOpenOnPhoneShouldLaunch
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.camera.PreviewFrame
import com.vayunmathur.library.wearlink.camera.WearCameraOp
import com.vayunmathur.library.wearlink.camera.WearCameraProtocol
import com.vayunmathur.library.wearlink.camera.WearCameraState
import com.vayunmathur.library.wearlink.camera.WearOpDecision
import com.vayunmathur.library.wearlink.camera.WearOpKind
import com.vayunmathur.library.wearlink.camera.clampWearZoom
import com.vayunmathur.library.wearlink.camera.decodeWearCameraOp
import com.vayunmathur.library.wearlink.camera.encodeWearCameraState
import com.vayunmathur.library.wearlink.camera.planWearCameraOp
import com.vayunmathur.library.wearlink.camera.wearZoomPreset
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** Capture action chosen by [ViewModelWearControls] for the phone's current mode. */
internal enum class WearCaptureAction {
    PHOTO,
    VIDEO_RECORD,
    HIGH_SPEED_RECORD,
}

/** Pure mode -> action dispatch for [WearCameraControls.shutter]. */
internal fun wearShutterAction(mode: CameraMode): WearCaptureAction = when {
    mode == CameraMode.SLOW_MO -> WearCaptureAction.HIGH_SPEED_RECORD
    mode.name in WearCameraProtocol.VIDEO_MODES -> WearCaptureAction.VIDEO_RECORD
    else -> WearCaptureAction.PHOTO
}

/** Pure mode -> action dispatch for [WearCameraControls.toggleRecording]. */
internal fun wearRecordToggleAction(mode: CameraMode): WearCaptureAction =
    if (mode == CameraMode.SLOW_MO) {
        WearCaptureAction.HIGH_SPEED_RECORD
    } else {
        WearCaptureAction.VIDEO_RECORD
    }

/**
 * Phone-side foreground gate for incoming watch ops: only [WearOpKind.OPEN_ON_PHONE]
 * (and idempotent [WearOpKind.PREVIEW_STOP]) may run when the Camera activity is
 * backgrounded or not showing the `"camera"` route (e.g. while in Settings).
 */
internal fun shouldAllowWearOp(
    kind: WearOpKind,
    phoneOpen: Boolean,
    foregroundRoute: String?,
): Boolean = when (kind) {
    WearOpKind.OPEN_ON_PHONE, WearOpKind.PREVIEW_STOP -> true
    else -> phoneOpen && foregroundRoute == "camera"
}

/**
 * Pure byte-level deduplicator for mirrored state publishes: avoids flooding the
 * conduit with identical `/camera/state` payloads while guaranteeing a fresh publish
 * on change or link reconnect (`force = true` / [reset]).
 */
internal class WearStateDeduplicator {
    private var lastPublished: ByteArray? = null

    fun shouldPublish(bytes: ByteArray, force: Boolean = false): Boolean {
        if (force) return true
        val prev = lastPublished ?: return true
        return !prev.contentEquals(bytes)
    }

    fun markPublished(bytes: ByteArray) {
        lastPublished = bytes.copyOf()
    }

    fun reset() {
        lastPublished = null
    }
}

/**
 * The camera control seam the watch ops execute against: every call is one
 * existing CameraViewModel action (mode/lens/zoom/flash/timer setters,
 * takePhoto/toggleRecording/toggleHighSpeedRecording), so a remote op can do
 * nothing the on-screen controls cannot. Tests drive this interface with a fake
 * instead of a camera.
 */
interface WearCameraControls {
    fun shutter()
    fun toggleRecording()
    fun setMode(modeName: String)
    fun setZoom(ratio: Float)
    fun setFlash(flashName: String)
    fun setTorch(enabled: Boolean)
    fun flipLens()
    fun setTimer(seconds: Int)
}

/** [WearCameraControls] over the live [CameraViewModel] extension actions. */
class ViewModelWearControls(private val viewModel: CameraViewModel) : WearCameraControls {
    override fun shutter() {
        when (wearShutterAction(viewModel.cameraMode.value)) {
            WearCaptureAction.HIGH_SPEED_RECORD -> viewModel.toggleHighSpeedRecording()
            WearCaptureAction.VIDEO_RECORD -> viewModel.toggleRecording()
            WearCaptureAction.PHOTO -> viewModel.takePhoto()
        }
    }

    override fun toggleRecording() {
        when (wearRecordToggleAction(viewModel.cameraMode.value)) {
            WearCaptureAction.HIGH_SPEED_RECORD -> viewModel.toggleHighSpeedRecording()
            WearCaptureAction.VIDEO_RECORD, WearCaptureAction.PHOTO -> viewModel.toggleRecording()
        }
    }

    override fun setMode(modeName: String) {
        val mode = runCatching { CameraMode.valueOf(modeName) }.getOrNull() ?: return
        viewModel.switchCameraMode(mode)
    }

    override fun setZoom(ratio: Float) = viewModel.setZoomRatio(ratio)

    override fun setFlash(flashName: String) {
        val mode = runCatching { FlashMode.valueOf(flashName) }.getOrNull() ?: return
        viewModel.setFlashMode(mode)
        viewModel.applyImageCaptureFlashMode()
    }

    override fun setTorch(enabled: Boolean) {
        if (viewModel.torchEnabled.value != enabled) viewModel.toggleTorch()
    }

    override fun flipLens() = viewModel.flipCamera()

    override fun setTimer(seconds: Int) {
        val duration = TimerDuration.entries.firstOrNull { it.seconds == seconds } ?: return
        viewModel.setTimerDuration(duration)
    }
}

/** Executes one planned op; rejects are logged and mirrored back via state, never faked. */
fun executeWearOp(op: WearCameraOp, state: WearCameraState, controls: WearCameraControls): WearOpDecision {
    val decision = planWearCameraOp(op, state)
    if (decision is WearOpDecision.Reject) return decision
    when (op.kind) {
        WearOpKind.SHUTTER -> controls.shutter()
        WearOpKind.RECORD_TOGGLE -> controls.toggleRecording()
        WearOpKind.SET_MODE -> controls.setMode(op.mode)
        WearOpKind.SET_ZOOM -> controls.setZoom(clampWearZoom(op.zoomRatio, state))
        WearOpKind.ZOOM_PRESET -> wearZoomPreset(state, op.zoomPresetIndex)?.let { controls.setZoom(it) }
        WearOpKind.SET_FLASH -> controls.setFlash(op.flash)
        WearOpKind.SET_TORCH -> controls.setTorch(op.torch)
        WearOpKind.FLIP_LENS -> controls.flipLens()
        WearOpKind.SET_TIMER -> controls.setTimer(op.timerSeconds)
        WearOpKind.PREVIEW_START, WearOpKind.PREVIEW_STOP, WearOpKind.OPEN_ON_PHONE -> Unit // handled by the sync, not the camera
    }
    return decision
}

/** Builds the mirrored state from the ViewModel's public flows. */
fun CameraViewModel.wearCameraState(
    previewStreaming: Boolean,
    lastCaptureAtMillis: Long = 0L,
    lastCaptureKind: String = "",
    phoneOpen: Boolean = false,
): WearCameraState {
    val (zoomMin, zoomMax) = currentZoomRange()
    return WearCameraState(
        mode = cameraMode.value.name,
        frontLens = lensFacing.value == CameraMetadata.LENS_FACING_FRONT,
        zoomRatio = zoomRatio.value,
        zoomPresets = availableZoomLevels.value.map { it.second },
        zoomMin = zoomMin,
        zoomMax = zoomMax,
        flash = flashMode.value.name,
        hasFlashUnit = hasFlashUnit.value,
        torch = torchEnabled.value,
        timerSeconds = timerDuration.value.seconds,
        timerCountdown = timerCountdown.value,
        recording = isRecording.value || camera2Recording.value,
        recordingSeconds = recordingDurationSec.value,
        capturing = isCapturing.value,
        previewStreaming = previewStreaming,
        lastCaptureAtMillis = lastCaptureAtMillis,
        lastCaptureKind = lastCaptureKind,
        phoneOpen = phoneOpen,
    )
}

/** Seam for launching the phone Camera app; tests substitute a recording fake. */
interface PhoneCameraLauncher {
    fun launchCamera()
}

/** Launches [MainActivity] as a new task top; the only phone-side launcher for the watch handoff. */
class AndroidPhoneCameraLauncher(private val context: Context) : PhoneCameraLauncher {
    override fun launchCamera() {
        // Shared launcher: PendingIntent background-start hardening on
        // Android 14+ lives there, not in a camera-local startActivity.
        val launched =
            com.vayunmathur.library.wearlink.conduit.OpenOnPhoneLauncher
                .launch(context, MainActivity::class.java, "")
        if (!launched) Log.status("WearCameraSync", "open-on-phone launch failed")
    }
}

/** Android JPEG encoder behind the pure pipeline seam (Bitmap.compress with buffer reuse). */
private object BitmapPreviewEncoder : PreviewJpegEncoder {
    private val lock = Any()
    private var reusableBitmap: Bitmap? = null
    private val reusableOut = ByteArrayOutputStream(16 * 1024)

    override fun encode(argb: IntArray, width: Int, height: Int, quality: Int): ByteArray =
        synchronized(lock) {
            val current = reusableBitmap
            val bitmap =
                if (current != null && !current.isRecycled && current.width == width && current.height == height) {
                    current
                } else {
                    current?.let { if (!it.isRecycled) it.recycle() }
                    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { reusableBitmap = it }
                }
            bitmap.setPixels(argb, 0, width, 0, 0, width, height)
            reusableOut.reset()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, reusableOut)
            reusableOut.toByteArray()
        }
}

/** One raw analysis frame waiting for the preview pump (sensor-oriented ARGB). */
private class RawPreviewFrame(val argb: IntArray, val width: Int, val height: Int, val rotationDegrees: Int)

/**
 * Phone side of the Camera watch companion over the Watch conduit client
 * (:library:wearlink `WearLinkClientNode`: a Messenger binding to the
 * Watch app's conduit service, not an RFCOMM link this app owns):
 * mirrored state + last-capture thumbnail are data items, watch ops are
 * messages executed through [ViewModelWearControls], and the live
 * viewfinder streams analysis frames as preview messages. Presence is
 * the peer-link Connected state the conduit reports; with the Watch app
 * absent the node reports `NotInstalled`/`Unavailable` and the sync
 * stays idle, and the state + thumbnail republish on Connected.
 *
 * Viewfinder design point: frames come from the phone's existing Camera2
 * analysis stream (small frames already), are converted and downscaled to
 * at most [WearCameraProtocol.PREVIEW_MAX_WIDTH] px wide, JPEG-encoded
 * once at that size, and sent at an adaptive
 * [WearCameraProtocol.PREVIEW_MIN_FPS]..[WearCameraProtocol.PREVIEW_MAX_FPS]
 * fps. The hand-off is latest-frame-only ([LatestOnlySlot]): the analysis
 * tap never blocks, converts only while the slot is free, and drops
 * (counted) otherwise, so the phone's capture/analysis path cannot stall
 * behind the watch link. Captured media stays on the phone; only the
 * thumbnail crosses the link.
 *
 * Phone-open gate: [setPhoneOpen] (driven by MainActivity's lifecycle)
 * publishes `phoneOpen` in the mirrored state. The watch shows its single
 * "Open in phone" button while it is false; its OPEN_ON_PHONE handoff is
 * handled here and actually launches [MainActivity] through
 * [phoneCameraLauncher] unless the app is already open. A conduit sync
 * trigger (see `sync/ConduitSyncTriggerReceiver`) or the open receiver
 * (see `sync/OpenOnPhoneReceiver`) starts this sync in a dead process, so
 * a queued handoff replays on registration and launches then; the sync
 * alone does not wake a dead process.
 */
class WearCameraSync private constructor(context: Context) {

    companion object {
        private const val TAG = "WearCameraSync"
        private const val STATE_PUBLISH_INTERVAL_MS = 250L
        private const val NANOS_PER_MS = 1_000_000L
        private const val SYNC_CONNECT_SETTLE_MS = 500L
        private const val MAX_PREVIEW_PACING_WAIT_MS = 40L

        @Volatile
        private var instance: WearCameraSync? = null

        /** The process-wide sync (activity/view-model must agree on one). */
        fun get(context: Context): WearCameraSync = instance ?: synchronized(this) {
            instance ?: WearCameraSync(context.applicationContext).also { instance = it }
        }
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
            Log.error(TAG, "Unhandled error in WearCameraSync coroutine", e)
        },
    )
    private val lifecycleLock = Any()
    private val foregroundTokens = mutableSetOf<Any>()
    private val viewModelFlow = MutableStateFlow<CameraViewModel?>(null)
    private val phoneOpenFlow = MutableStateFlow(false)
    private val publishMutex = Mutex()
    private val stateDeduplicator = WearStateDeduplicator()

    /** Set by MainActivity once the camera ViewModel exists; cleared on onDestroy. */
    var viewModel: CameraViewModel?
        get() = viewModelFlow.value
        set(value) {
            val stoppedPreview = synchronized(lifecycleLock) {
                val previous = viewModelFlow.value
                viewModelFlow.value = value
                if (previous != null && previous !== value) {
                    previous.wearPreviewTap = null
                    previous.wearPreviewBitmapTap = null
                    previous.wearPreviewActiveMutable.value = false
                }
                if (value == null && previewWanted) {
                    stopPreviewLocked()
                } else {
                    false
                }
            }
            if (stoppedPreview) scope.launch { publishState() }
        }

    /** Clears [vm] only if it is still the active ViewModel (safe across recreations). */
    fun clearViewModel(vm: CameraViewModel) {
        val stoppedPreview = synchronized(lifecycleLock) {
            if (viewModelFlow.value !== vm) return
            vm.wearPreviewTap = null
            vm.wearPreviewBitmapTap = null
            vm.wearPreviewActiveMutable.value = false
            viewModelFlow.value = null
            if (previewWanted) stopPreviewLocked() else false
        }
        if (stoppedPreview) scope.launch { publishState() }
    }

    /** True while MainActivity is started in the foreground; published in the mirrored state. */
    @Volatile
    var phoneOpen: Boolean = false
        private set

    /** Launcher for the open-on-phone handoff; replaceable in tests. */
    @Volatile
    var phoneCameraLauncher: PhoneCameraLauncher = AndroidPhoneCameraLauncher(appContext)

    /** Marks one foreground [MainActivity] instance started. */
    fun onActivityStarted(token: Any) {
        val changed = synchronized(lifecycleLock) {
            foregroundTokens.add(token)
            setPhoneOpenLocked(true)
        }
        if (changed) scope.launch { publishState() }
    }

    /** Marks one foreground [MainActivity] instance stopped; closes phoneOpen when none remain. */
    fun onActivityStopped(token: Any) {
        val changed = synchronized(lifecycleLock) {
            foregroundTokens.remove(token)
            if (foregroundTokens.isEmpty()) setPhoneOpenLocked(false) else false
        }
        if (changed) scope.launch { publishState() }
    }

    /**
     * Marks the phone Camera app open/closed and republishes immediately:
     * opening is what lets the watch leave its open-on-phone button, and
     * closing stops the preview and returns the watch to that button.
     */
    fun setPhoneOpen(open: Boolean) {
        val changed = synchronized(lifecycleLock) {
            if (!open) foregroundTokens.clear()
            setPhoneOpenLocked(open)
        }
        if (changed) scope.launch { publishState() }
    }

    private fun setPhoneOpenLocked(open: Boolean): Boolean {
        if (phoneOpen == open) return false
        phoneOpen = open
        phoneOpenFlow.value = open
        if (!open && previewWanted) stopPreviewLocked()
        return true
    }

    /** Handles one open-on-phone handoff; launches only when the app is not already open. */
    fun handleOpenOnPhone(kind: WearOpKind) {
        if (wearOpenOnPhoneShouldLaunch(phoneOpen, kind)) phoneCameraLauncher.launchCamera()
    }

    private val _linkState = MutableStateFlow<WearLinkState>(WearLinkState.Stopped)

    @Volatile
    private var previewWanted = false
    private val previewSlot = LatestOnlySlot<RawPreviewFrame>()
    private val previewSignal = Channel<Unit>(Channel.CONFLATED)
    private val previewRate = AdaptivePreviewRate()
    private val previewProcessor = PreviewFrameProcessor(BitmapPreviewEncoder)
    private var previewJob: Job? = null
    private var stateJob: Job? = null
    private var thumbnailJob: Job? = null
    private var frameSequence = 0L
    private var lastThumbnail: Bitmap? = null

    @Volatile
    private var lastCaptureAtMillis = 0L

    @Volatile
    private var lastCaptureKind = ""

    private val listener = object : WearLinkListener {
        override fun onMessage(path: String, body: ByteArray) {
            if (path != WearCameraProtocol.OP_PATH) return
            val op = decodeWearCameraOp(body) ?: run {
                Log.status(TAG, "ignoring malformed wear op")
                return
            }
            when (op.kind) {
                WearOpKind.OPEN_ON_PHONE -> handleOpenOnPhone(op.kind)
                WearOpKind.PREVIEW_STOP -> stopPreview()
                WearOpKind.PREVIEW_START -> {
                    val vm = viewModelFlow.value
                    if (!shouldAllowWearOp(op.kind, phoneOpen, vm?.foregroundRoute)) {
                        Log.status(TAG, "rejected wear op ${op.kind}: camera not foreground")
                        return
                    }
                    startPreview()
                }
                else -> {
                    val vm = viewModelFlow.value ?: return
                    if (!shouldAllowWearOp(op.kind, phoneOpen, vm.foregroundRoute)) {
                        Log.status(TAG, "rejected wear op ${op.kind}: camera not foreground")
                        return
                    }
                    scope.launch {
                        val decision = withContext(Dispatchers.Main) {
                            if (!shouldAllowWearOp(op.kind, phoneOpen, vm.foregroundRoute)) {
                                WearOpDecision.Reject("camera not foreground")
                            } else {
                                val state = vm.wearCameraState(
                                    previewWanted,
                                    lastCaptureAtMillis,
                                    lastCaptureKind,
                                    phoneOpen,
                                )
                                executeWearOp(op, state, ViewModelWearControls(vm))
                            }
                        }
                        if (decision is WearOpDecision.Reject) {
                            Log.status(TAG, "rejected wear op ${op.kind}: ${decision.reason}")
                        }
                        publishState()
                    }
                }
            }
        }
    }

    // Conduit appId = first path segment of the camera paths (the
    // ConduitProtocol route key), not the RFCOMM handshake capability.
    private val node = WearLinkClientNode(
        appContext,
        ConduitProtocol.routeKey(WearCameraProtocol.STATE_PATH),
        listener,
    )
    private var started = false

    fun start() {
        synchronized(lifecycleLock) {
            if (started) return
            started = true
        }
        scope.launch {
            node.state.collect { linkState ->
                _linkState.value = linkState
                if (linkState is WearLinkState.Connected) {
                    publishState(force = true)
                    publishThumbnail(lastThumbnail)
                } else {
                    publishMutex.withLock { stateDeduplicator.reset() }
                    if (previewWanted) {
                        // Link down: the stream stops honestly; the watch must
                        // ask again on the next session.
                        stopPreview()
                    }
                }
            }
        }
        node.start()
        startThumbnailObserver()
        startStateLoop()
    }

    /** Waits briefly for the initial conduit link to settle (for BroadcastReceiver goAsync). */
    internal suspend fun awaitInitialSyncSettlement() {
        val settled = node.state.first { state ->
            state !is WearLinkState.Stopped && state !is WearLinkState.Connecting
        }
        if (settled is WearLinkState.Connected) {
            delay(SYNC_CONNECT_SETTLE_MS)
        }
    }

    // -- Mirrored state + thumbnail -------------------------------------------

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun startThumbnailObserver() {
        if (thumbnailJob != null) return
        thumbnailJob = scope.launch {
            viewModelFlow
                .flatMapLatest { vm -> vm?.galleryThumbnail ?: emptyFlow() }
                .collect { thumb -> onThumbnailChanged(thumb) }
        }
    }

    private fun startStateLoop() {
        if (stateJob != null) return
        stateJob = scope.launch {
            phoneOpenFlow.collectLatest { open ->
                publishState()
                if (!open) return@collectLatest
                while (true) {
                    delay(STATE_PUBLISH_INTERVAL_MS)
                    publishState()
                }
            }
        }
    }

    private suspend fun publishState(force: Boolean = false) {
        if (node.state.value !is WearLinkState.Connected) return
        val vm = viewModelFlow.value
        val open = phoneOpen
        val state = if (vm != null) {
            withContext(Dispatchers.Main) {
                vm.wearCameraState(previewWanted, lastCaptureAtMillis, lastCaptureKind, open)
            }
        } else {
            WearCameraState(phoneOpen = false)
        }
        val bytes = encodeWearCameraState(state)
        publishMutex.withLock {
            if (node.state.value !is WearLinkState.Connected) return
            if (!stateDeduplicator.shouldPublish(bytes, force = force)) return
            if (node.putData(WearCameraProtocol.STATE_PATH, bytes)) {
                stateDeduplicator.markPublished(bytes)
            }
        }
    }

    private fun onThumbnailChanged(thumb: Bitmap?) {
        if (thumb == null || thumb === lastThumbnail) return
        lastThumbnail = thumb
        val vm = viewModelFlow.value
        if (vm != null) {
            lastCaptureAtMillis = System.currentTimeMillis()
            lastCaptureKind =
                if (vm.cameraMode.value.name in WearCameraProtocol.VIDEO_MODES) "VIDEO" else "PHOTO"
        }
        scope.launch {
            publishThumbnail(thumb)
            publishState()
        }
    }

    private suspend fun publishThumbnail(thumb: Bitmap?) {
        if (thumb == null || thumb.isRecycled) return
        if (node.state.value !is WearLinkState.Connected) return
        val (width, height) = previewDimensions(thumb.width, thumb.height)
        val scaled = if (width == thumb.width) thumb else Bitmap.createScaledBitmap(thumb, width, height, true)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, WearCameraProtocol.PREVIEW_JPEG_QUALITY, out)
        if (scaled !== thumb) scaled.recycle()
        node.putData(WearCameraProtocol.THUMBNAIL_PATH, out.toByteArray())
    }

    // -- Live viewfinder --------------------------------------------------------

    private fun startPreview() {
        val startedNow = synchronized(lifecycleLock) {
            val vm = viewModelFlow.value ?: return
            if (!phoneOpen || previewWanted) return
            previewWanted = true
            previewRate.reset()
            previewSlot.clear()
            vm.wearPreviewActiveMutable.value = true
            vm.wearPreviewTap = { frame ->
                // Overwrite-latest + fused downscale: convert only the watch-sized
                // output pixels (~43K px) and overwrite any waiting frame so the
                // pump always sends the freshest sensor frame instead of a stale one.
                if (previewWanted) {
                    val (dstWidth, dstHeight) = previewDimensions(frame.width, frame.height)
                    val argb = Yuv420ToArgb.convertDownscaled(
                        frame.planes,
                        frame.width,
                        frame.height,
                        dstWidth,
                        dstHeight,
                    )
                    if (argb != null) {
                        previewSlot.offerLatest(RawPreviewFrame(argb, dstWidth, dstHeight, frame.rotationDegrees))
                        previewSignal.trySend(Unit)
                    }
                }
            }
            vm.wearPreviewBitmapTap = { bitmap, rotationDegrees ->
                try {
                    if (previewWanted && !bitmap.isRecycled) {
                        val width = bitmap.width
                        val height = bitmap.height
                        if (width > 0 && height > 0) {
                            val argb = IntArray(width * height)
                            bitmap.getPixels(argb, 0, width, 0, 0, width, height)
                            previewSlot.offerLatest(RawPreviewFrame(argb, width, height, rotationDegrees))
                            previewSignal.trySend(Unit)
                        }
                    }
                } finally {
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
            }
            previewJob?.cancel()
            previewJob = scope.launch { previewPump() }
            true
        }
        if (startedNow) scope.launch { publishState() }
    }

    private fun stopPreviewLocked(): Boolean {
        val wasWanted = previewWanted
        previewWanted = false
        viewModelFlow.value?.let { vm ->
            vm.wearPreviewTap = null
            vm.wearPreviewBitmapTap = null
            vm.wearPreviewActiveMutable.value = false
        }
        previewJob?.cancel()
        previewJob = null
        previewSlot.clear()
        return wasWanted
    }

    private fun stopPreview() {
        val stopped = synchronized(lifecycleLock) { stopPreviewLocked() }
        if (stopped) scope.launch { publishState() }
    }

    private suspend fun previewPump() {
        while (previewWanted) {
            val raw = previewSlot.take()
            if (raw == null) {
                previewSignal.receive()
                continue
            }
            val startedAt = System.nanoTime()
            val encoded = previewProcessor.process(raw.argb, raw.width, raw.height)
            if (encoded == null) {
                previewRate.onSendFailed()
                continue
            }
            frameSequence++
            val body = PreviewFrame.encode(
                sequence = frameSequence,
                timestampMillis = SystemClock.elapsedRealtime(),
                width = encoded.width,
                height = encoded.height,
                rotationDegrees = raw.rotationDegrees,
                jpeg = encoded.jpeg,
            )
            // requireAck = true keeps at most one preview frame in flight on the RFCOMM
            // socket while ConduitOutboundQueue coalesces newer frames to the single
            // latest one, eliminating Bluetooth kernel TX bufferbloat.
            val sent = node.sendMessage(WearCameraProtocol.PREVIEW_FRAME_PATH, body, requireAck = true)
            val durationMs = (System.nanoTime() - startedAt) / NANOS_PER_MS
            if (sent) previewRate.onFrameSent(durationMs) else previewRate.onSendFailed()
            val rawWaitMs = (previewRate.intervalMillis - durationMs).coerceAtLeast(0L)
            val waitMs = if (sent) rawWaitMs.coerceAtMost(MAX_PREVIEW_PACING_WAIT_MS) else rawWaitMs
            if (waitMs > 0L) delay(waitMs)
        }
    }

}
