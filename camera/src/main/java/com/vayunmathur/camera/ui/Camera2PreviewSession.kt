package com.vayunmathur.camera.ui

import android.content.Context
import android.hardware.camera2.CameraManager
import com.vayunmathur.camera.domain.LensFacing
import com.vayunmathur.camera.platform.camera2.AndroidCamera2Driver
import com.vayunmathur.camera.platform.camera2.Camera2ErrorKind
import com.vayunmathur.camera.platform.camera2.Camera2Executor
import com.vayunmathur.camera.platform.camera2.Camera2IdResolution
import com.vayunmathur.camera.platform.camera2.Camera2IdResolver
import com.vayunmathur.camera.platform.camera2.Camera2Session
import com.vayunmathur.camera.platform.camera2.CharacteristicsFacade
import com.vayunmathur.camera.platform.camera2.FrameSize
import com.vayunmathur.camera.platform.camera2.LensCharacteristicsSnapshot
import com.vayunmathur.camera.platform.camera2.OnceErrorReporter
import com.vayunmathur.camera.platform.camera2.PreviewSurfaceBridge
import com.vayunmathur.camera.platform.camera2.PreviewSurfaceEvent
import com.vayunmathur.camera.platform.camera2.RawRingConfig
import com.vayunmathur.camera.platform.camera2.RawRingGate
import com.vayunmathur.camera.platform.camera2.ReprocessRingConfig
import com.vayunmathur.camera.platform.camera2.ReprocessRingGate
import com.vayunmathur.camera.platform.camera2.SessionState
import com.vayunmathur.camera.platform.camera2.StillResolutionTarget
import com.vayunmathur.camera.platform.camera2.StreamSelection
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Executor + bridge + session for one resolved Camera2 id; built once off-main
 * via [build], closed once. Init/runtime fatal errors share [OnceErrorReporter]
 * so the ViewModel fallback latch is signalled at most once per holder.
 */
internal class Camera2PreviewSession(
    private val context: Context,
    private val lensFacing: LensFacing?,
    onError: (String) -> Unit = {},
    private val analysisConsumer: com.vayunmathur.camera.platform.camera2.AnalysisConsumer? = null,
    private val stillResolution: StillResolutionTarget = StillResolutionTarget(),
    private val rawRingEnabled: Boolean = false,
) {
    val executor = Camera2Executor("Camera2Preview-${lensFacing?.name ?: "unknown"}")

    @Volatile
    var session: Camera2Session? = null
        private set

    @Volatile
    private var resolvedCameraId: String? = null

    private val closedFlag = AtomicBoolean(false)
    private val closed: Boolean get() = closedFlag.get()

    /** Invoked (on the session executor) when a pipeline failure should rebuild degraded. */
    @Volatile
    var rebuildHandler: (() -> Unit)? = null

    /** Output-profile rung; advances only on pipeline/configure/HAL streaming failures. */
    @Volatile
    internal var profileIndex = 0
        private set

    /** True after a transient policy/disconnect interruption until clean resume restores preview. */
    @Volatile
    private var transientInterrupted = false

    /** One rebuild at a time: a dying session reports several errors for one failure. */
    private val rebuildInFlight = AtomicBoolean(false)

    @Volatile
    private var lastError: String? = null

    private var facadeSnapshot: LensCharacteristicsSnapshot? = null

    val bridge: PreviewSurfaceBridge =
        PreviewSurfaceBridge { event ->
            if (closed || executor.isShutdown) return@PreviewSurfaceBridge
            val liveSession = session
            val liveCameraId = resolvedCameraId
            if (liveSession == null || liveCameraId == null) return@PreviewSurfaceBridge
            when (event) {
                is PreviewSurfaceEvent.Available -> {
                    val size = FrameSize(event.width, event.height)
                    pinPreviewStream(size)
                    executor.runIfAlive { liveSession.open(liveCameraId, event.surface, size) }
                }
                is PreviewSurfaceEvent.SizeChanged -> {
                    // Reopen at the new size so the stream is re-validated up front.
                    val size = FrameSize(event.width, event.height)
                    pinPreviewStream(size)
                    executor.runIfAlive {
                        liveSession.close()
                        liveSession.open(liveCameraId, event.surface, size)
                    }
                }
                is PreviewSurfaceEvent.Destroyed -> executor.runIfAlive { liveSession.close() }
            }
        }

    /** Pins the bridge's buffer to the selected preview size before `open` configures the HAL. */
    private fun pinPreviewStream(requested: FrameSize) {
        val snapshot = facadeSnapshot ?: return
        val selected =
            StreamSelection.selectSessionPreviewSize(requested, snapshot, bridge.displayRotationDegrees)
                ?: return
        bridge.setPreviewStream(selected, snapshot.sensorOrientationDegrees, lensFacing)
    }

    private val errorGate = OnceErrorReporter(onError)

    internal val hasReportedFatalError: Boolean get() = errorGate.hasReported

    @Volatile
    private var pendingInitError: String? = null

    /** Resolves the Camera2 id and characteristics off-main on `Dispatchers.Default`. */
    suspend fun build() {
        if (session != null || closed || executor.isShutdown) return
        var built: Camera2Session? = null
        try {
            withContext(Dispatchers.Default) {
                if (closed || executor.isShutdown) return@withContext
                val manager = context.getSystemService(CameraManager::class.java)
                if (manager == null) {
                    pendingInitError = "Camera2 preview init failed for facing $lensFacing: no CameraManager"
                    return@withContext
                }
                val resolution = Camera2IdResolver.resolve(lensFacing, CharacteristicsFacade.cameraIdFacings(manager))
                when (resolution) {
                    is Camera2IdResolution.Unavailable -> pendingInitError = resolution.reason
                    is Camera2IdResolution.Resolved -> {
                        if (closed || executor.isShutdown) return@withContext
                        resolvedCameraId = resolution.cameraId
                        val facade = CharacteristicsFacade.tryFromCameraManager(manager, resolution.cameraId)
                        if (facade == null) {
                            pendingInitError =
                                "Camera2 preview init failed for facing $lensFacing: " +
                                "getCameraCharacteristics failed for Camera2 id ${resolution.cameraId}"
                            return@withContext
                        }
                        if (closed || executor.isShutdown) return@withContext
                        facadeSnapshot = facade.snapshot
                        built = buildSessionForProfile(facade.snapshot, manager)
                    }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            runCatching { built?.close() }
            throw e
        } catch (e: IllegalStateException) {
            pendingInitError = "Camera2 preview init failed for facing $lensFacing: ${e.message}"
        } catch (e: IllegalArgumentException) {
            pendingInitError = "Camera2 preview init failed for facing $lensFacing: ${e.message}"
        } catch (e: SecurityException) {
            pendingInitError = "Camera2 preview init failed for facing $lensFacing: ${e.message}"
        }
        if (closed || executor.isShutdown) {
            runCatching { built?.close() }
            return
        }
        session = built
        if (closed || executor.isShutdown) {
            session = null
            runCatching { built?.close() }
        }
    }

    /**
     * Builds one session for the current output profile. Optional outputs are
     * shed rung by rung on pipeline failures (JPEG_R + Night RAW ring, then YUV
     * ring, then analysis, then high-res stills); RAW ring is only enabled when
     * Night RAW burst capture is active ([rawRingEnabled]).
     */
    internal fun buildSessionForProfile(
        snapshot: LensCharacteristicsSnapshot,
        manager: CameraManager,
    ): Camera2Session? {
        if (closed || executor.isShutdown) return null
        val driverHandler = executor.handlerOrNull() ?: return null
        val driver = AndroidCamera2Driver(manager, driverHandler)
        return Camera2Session(
            driver = driver,
            executor = executor,
            snapshot = snapshot,
            ringConfig = ReprocessRingConfig(enabled = profileIndex < 2 && ReprocessRingGate.ENABLED),
            rawRingConfig = RawRingConfig(enabled = rawRingEnabled && profileIndex < 1 && RawRingGate.ENABLED),
            analysisConsumer = if (profileIndex < 3) analysisConsumer else null,
            ultraHdrEnabled = profileIndex < 1,
            highResolutionStillEnabled = profileIndex < 4,
            stillResolution = stillResolution,
            listener =
                object : Camera2Session.Listener {
                    override fun onStreaming(previewSize: FrameSize) {
                        transientInterrupted = false
                        facadeSnapshot?.let { snap ->
                            bridge.setPreviewStream(previewSize, snap.sensorOrientationDegrees, lensFacing)
                        }
                    }

                    override fun onError(
                        message: String,
                        kind: Camera2ErrorKind,
                    ) {
                        handleSessionError(message, kind)
                    }
                },
        )
    }

    /** Routes session errors: only pipeline faults degrade [profileIndex] or latch [errorGate]. */
    internal fun handleSessionError(
        message: String,
        kind: Camera2ErrorKind,
    ) {
        Log.status("Camera2Preview", "$kind: $message")
        lastError = message
        if (kind == Camera2ErrorKind.TRANSIENT) {
            transientInterrupted = true
            return
        }
        if (!closed &&
            profileIndex < MAX_PROFILE_INDEX &&
            rebuildInFlight.compareAndSet(false, true)
        ) {
            Log.status("Camera2Preview", "profile $profileIndex failed; rebuilding degraded")
            rebuildHandler?.invoke()
        } else if (profileIndex >= MAX_PROFILE_INDEX) {
            errorGate.report(message)
        }
    }

    /** Closes the failed session and builds the next profile rung; null when exhausted/closed. */
    suspend fun rebuildNext(): Camera2Session? {
        if (closed || executor.isShutdown || profileIndex >= MAX_PROFILE_INDEX) {
            rebuildInFlight.set(false)
            return null
        }
        profileIndex++
        return rebuildForCurrentProfile()
    }

    /** Resets [profileIndex] to 0 on clean resume after camera access is restored and reopens if closed. */
    suspend fun onCleanResume(): Camera2Session? {
        if (closed || executor.isShutdown) return null
        val current = session
        if (current != null && current.state != SessionState.CLOSED && !transientInterrupted) {
            return current
        }
        transientInterrupted = false
        if (profileIndex != 0) {
            if (!rebuildInFlight.compareAndSet(false, true)) return current
            profileIndex = 0
            return rebuildForCurrentProfile()
        }
        if (current != null) openOnLiveSurface(current)
        return current
    }

    private fun openOnLiveSurface(target: Camera2Session) {
        val liveSurface = bridge.state.surface
        val cameraId = resolvedCameraId
        if (liveSurface != null && cameraId != null && !closed && !executor.isShutdown) {
            val size = FrameSize(bridge.state.width, bridge.state.height)
            pinPreviewStream(size)
            executor.runIfAlive { target.open(cameraId, liveSurface, size) }
        }
    }

    private suspend fun rebuildForCurrentProfile(): Camera2Session? {
        val snapshot = facadeSnapshot
        if (snapshot == null) {
            rebuildInFlight.set(false)
            return null
        }
        val previous = session
        session = null
        executor.runIfAlive { previous?.close() }
        var built: Camera2Session? = null
        try {
            built =
                withContext(Dispatchers.Default) {
                    if (closed || executor.isShutdown) return@withContext null
                    val manager = context.getSystemService(CameraManager::class.java) ?: return@withContext null
                    buildSessionForProfile(snapshot, manager)
                }
        } catch (e: kotlinx.coroutines.CancellationException) {
            runCatching { built?.close() }
            rebuildInFlight.set(false)
            throw e
        }
        if (closed || executor.isShutdown) {
            runCatching { built?.close() }
            rebuildInFlight.set(false)
            return null
        }
        if (built == null) errorGate.report(lastError ?: "Camera2 preview failed to build")
        session = built
        if (closed || executor.isShutdown) {
            session = null
            runCatching { built?.close() }
            rebuildInFlight.set(false)
            return null
        }
        rebuildInFlight.set(false)
        // The bridge will not re-fire Available for the existing texture, so open on the live surface.
        if (built != null) openOnLiveSurface(built)
        return built
    }

    /** Delivers a recorded init failure to onError, at most once. */
    fun deliverPendingError() {
        if (closed || executor.isShutdown) {
            pendingInitError = null
            return
        }
        val message = pendingInitError ?: return
        pendingInitError = null
        Log.status("Camera2Preview", message)
        errorGate.report(message)
    }

    /** True after [close]; pending rebuilds must not run. */
    fun isClosedForRebuild(): Boolean = closed

    fun close() {
        if (!closedFlag.compareAndSet(false, true)) return
        val s = session
        session = null
        if (s != null) {
            s.closeAndShutdown()
        } else {
            executor.shutdown()
        }
    }

    private companion object {
        /** Last degrade rung (preview + standard-rate JPEG only). */
        const val MAX_PROFILE_INDEX = 4
    }
}
