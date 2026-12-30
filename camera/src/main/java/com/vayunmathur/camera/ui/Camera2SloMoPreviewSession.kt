package com.vayunmathur.camera.ui

import android.content.Context
import android.hardware.camera2.CameraManager
import com.vayunmathur.camera.domain.LensFacing
import com.vayunmathur.camera.platform.Camera2RecordingCore
import com.vayunmathur.camera.platform.camera2.AndroidCamera2Driver
import com.vayunmathur.camera.platform.camera2.Camera2Executor
import com.vayunmathur.camera.platform.camera2.Camera2HighSpeedSession
import com.vayunmathur.camera.platform.camera2.Camera2IdResolution
import com.vayunmathur.camera.platform.camera2.Camera2IdResolver
import com.vayunmathur.camera.platform.camera2.CharacteristicsFacade
import com.vayunmathur.camera.platform.camera2.HighSpeedPlanner
import com.vayunmathur.camera.platform.camera2.OnceErrorReporter
import com.vayunmathur.camera.platform.camera2.PreviewSurfaceBridge
import com.vayunmathur.camera.platform.camera2.PreviewSurfaceEvent
import com.vayunmathur.camera.platform.camera2.RecordingSessionOwnership
import com.vayunmathur.camera.platform.toCustomRecordingConfig
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

internal class Camera2SloMoPreviewSession(
    private val context: Context,
    private val lensFacing: LensFacing?,
    onError: (String) -> Unit = {},
) {
    val executor = Camera2Executor("Camera2SloMoPreview-${lensFacing?.name ?: "unknown"}")

    @Volatile var session: Camera2HighSpeedSession? = null
        private set

    @Volatile private var core: Camera2RecordingCore? = null

    @Volatile private var resolvedCameraId: String? = null

    @Volatile private var selection: com.vayunmathur.camera.platform.camera2.HighSpeedSelection? = null

    @Volatile private var sensorOrientationDegrees: Int = 90

    /** Muxer orientation hint for the next recording, set at record press. */
    @Volatile private var orientationDegrees: Int = 0

    @Volatile private var lastPreviewSurface: android.view.Surface? = null

    @Volatile private var recordingFile: java.io.File? = null

    @Volatile private var recordCallback: ((java.io.File, Boolean) -> Unit)? = null

    @Volatile private var recordStartedAtMs: Long = 0L

    private val closedFlag = AtomicBoolean(false)
    private val closed: Boolean get() = closedFlag.get()
    private val errorGate = OnceErrorReporter(onError)

    @Volatile private var pendingInitError: String? = null

    private fun openWithEncoderSurface(
        liveSession: Camera2HighSpeedSession,
        liveCore: Camera2RecordingCore,
        cameraId: String,
        surface: android.view.Surface,
    ) {
        // Constrained high-speed sessions reject outputs outside the HFR size list.
        selection?.let { bridge.setPreviewStream(it.size, sensorOrientationDegrees, lensFacing) }
        val encoderSurface = liveCore.prepareEncoderSurface()
        if (encoderSurface == null) {
            errorGate.report("slo-mo encoder surface unavailable")
        } else {
            liveSession.open(cameraId, encoderSurface, surface)
        }
    }

    val bridge: PreviewSurfaceBridge =
        PreviewSurfaceBridge { event ->
            if (closed || executor.isShutdown) return@PreviewSurfaceBridge
            val liveSession = session
            val liveCameraId = resolvedCameraId
            val liveCore = core
            if (liveSession == null || liveCameraId == null || liveCore == null) return@PreviewSurfaceBridge
            when (event) {
                is PreviewSurfaceEvent.Available -> {
                    lastPreviewSurface = event.surface
                    executor.runIfAlive { openWithEncoderSurface(liveSession, liveCore, liveCameraId, event.surface) }
                }
                is PreviewSurfaceEvent.SizeChanged -> {
                    executor.runIfAlive {
                        liveSession.close()
                        openWithEncoderSurface(liveSession, liveCore, liveCameraId, event.surface)
                    }
                }
                is PreviewSurfaceEvent.Destroyed -> {
                    lastPreviewSurface = null
                    executor.runIfAlive { liveSession.close() }
                }
            }
        }

    suspend fun build() {
        if (session != null || closed || executor.isShutdown) return
        var built: Camera2HighSpeedSession? = null
        var builtCore: Camera2RecordingCore? = null
        try {
            withContext(Dispatchers.Default) {
                if (closed || executor.isShutdown) return@withContext
                val manager = context.getSystemService(CameraManager::class.java)
                if (manager == null) {
                    pendingInitError = "Camera2 slo-mo preview init failed for facing $lensFacing: no CameraManager"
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
                                "Camera2 slo-mo preview init failed for facing $lensFacing: " +
                                "getCameraCharacteristics failed for Camera2 id ${resolution.cameraId}"
                            return@withContext
                        }
                        val selection = HighSpeedPlanner.select(facade.snapshot)
                        if (selection == null) {
                            pendingInitError =
                                "no constrained high-speed slo-mo point " +
                                "(id=${resolution.cameraId} facing=$lensFacing " +
                                "snapshotFacing=${facade.snapshot.lensFacing} " +
                                "constrained=${facade.snapshot.supportsConstrainedHighSpeedVideo})"
                            return@withContext
                        }
                        if (closed || executor.isShutdown) return@withContext
                        this@Camera2SloMoPreviewSession.selection = selection
                        sensorOrientationDegrees = facade.snapshot.sensorOrientationDegrees
                        val driverHandler = executor.handlerOrNull() ?: return@withContext
                        val driver = AndroidCamera2Driver(manager, driverHandler)
                        builtCore =
                            Camera2RecordingCore(
                                config = selection.toCustomRecordingConfig().copy(audioEnabled = false),
                                initialBitrateBps = { SLOMO_PREVIEW_BITRATE_BPS },
                                ownership = RecordingSessionOwnership.EXTERNALLY_OWNED,
                            )
                        built =
                            Camera2HighSpeedSession(
                                driver = driver,
                                executor = executor,
                                snapshot = facade.snapshot,
                                listener =
                                    object : Camera2HighSpeedSession.Listener {
                                        override fun onError(message: String) {
                                            Log.status("Camera2SloMoPreview", message)
                                            errorGate.report(message)
                                        }
                                    },
                            )
                    }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            runCatching { built?.close() }
            builtCore?.release()
            throw e
        } catch (e: IllegalStateException) {
            pendingInitError = "Camera2 slo-mo preview init failed for facing $lensFacing: ${e.message}"
        } catch (e: IllegalArgumentException) {
            pendingInitError = "Camera2 slo-mo preview init failed for facing $lensFacing: ${e.message}"
        } catch (e: SecurityException) {
            pendingInitError = "Camera2 slo-mo preview init failed for facing $lensFacing: ${e.message}"
        }
        if (closed || executor.isShutdown) {
            runCatching { built?.close() }
            builtCore?.release()
            return
        }
        session = built
        core = builtCore
        if (closed || executor.isShutdown) {
            session = null
            core = null
            runCatching { built?.close() }
            builtCore?.release()
        }
    }

    /** The record control the ViewModel drives; session/core stay owned here. */
    fun recordingControl(): com.vayunmathur.camera.platform.SloMoRecordingControl =
        com.vayunmathur.camera.platform.SloMoRecordingControl(
            start = { file, callback -> startRecording(file, callback) },
            stop = { stopRecording() },
            setOrientationDegrees = { orientationDegrees = it },
        )

    private fun startRecording(
        file: java.io.File,
        callback: (java.io.File, Boolean) -> Unit,
    ) {
        val liveSession = session
        val liveCore = core
        if (liveSession == null || liveCore == null || closed) {
            callback(file, false)
            return
        }
        recordingFile = file
        recordCallback = callback
        recordStartedAtMs = android.os.SystemClock.elapsedRealtime()
        try {
            liveCore.setupMuxerAndAudio(file, orientationDegrees)
            liveCore.startVideoCodec()
            liveCore.markSessionStreaming()
            liveCore.startDrain()
        } catch (e: Exception) {
            Log.error("Camera2SloMoPreview", "slo-mo recording failed to start", e)
            recordingFile = null
            recordCallback = null
            callback(file, false)
        }
    }

    private fun stopRecording() {
        val liveSession = session
        val liveCore = core
        val file = recordingFile
        val callback = recordCallback
        val wallMs = android.os.SystemClock.elapsedRealtime() - recordStartedAtMs
        recordingFile = null
        recordCallback = null
        if (liveSession == null || liveCore == null || file == null || callback == null) return
        // Drain/muxer finalization blocks; run it off every UI/executor thread.
        Thread({
            var ok = false
            try {
                // Wait for the camera executor to stop repeating and signal EOS
                // before joining drain threads; fall back if the session already closed.
                val eosLatch = java.util.concurrent.CountDownLatch(1)
                val posted =
                    runCatching {
                        liveSession.stopRecording {
                            liveCore.signalVideoEos()
                            eosLatch.countDown()
                        }
                        true
                    }.getOrDefault(false)
                if (!posted || !eosLatch.await(EOS_STOP_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                    liveCore.signalVideoEos()
                }
                liveCore.joinDrainAndAudio()
                liveCore.finishMuxer()
                val validation =
                    com.vayunmathur.camera.platform.Camera2VideoRecordingEngine
                        .validateOutput(file)
                ok = validation.readable && sloMoOutputStretched(file, wallMs)
                Log.debug(
                    "Camera2SloMoPreview",
                    "slo-mo finalized readable=${validation.readable} stretchedOk=$ok wallMs=$wallMs",
                )
            } catch (e: Exception) {
                Log.error("Camera2SloMoPreview", "slo-mo finalize failed", e)
            } finally {
                rebuildCoreForNextRecording()
                callback(file, ok)
            }
        }, "Camera2SloMoFinalize").start()
    }

    private fun sloMoOutputStretched(
        file: java.io.File,
        wallMs: Long,
    ): Boolean =
        selection?.let { sel ->
            com.vayunmathur.camera.platform
                .verifySloMoOutputStretched(file, sel, wallMs)
        } ?: false

    /**
     * The shared core is spent after one recording (its lifecycle is
     * terminal at FINALIZED): release it, build a fresh one for the
     * same selection, and reopen the session onto the last preview
     * surface so the viewfinder and the next recording work.
     */
    private fun rebuildCoreForNextRecording() {
        val sel = selection ?: return
        val liveSession = session
        // Close the high-speed session BEFORE releasing the old encoder surface
        // so the HAL is no longer targeting a freed surface.
        if (liveSession != null) {
            runCatching { liveSession.close() }
        }
        try {
            core?.release()
        } catch (e: IllegalStateException) {
            Log.debug("Camera2SloMoPreview", "core.release failed during rebuild", e)
        }
        if (closed) {
            core = null
            return
        }
        val fresh =
            Camera2RecordingCore(
                config = sel.toCustomRecordingConfig().copy(audioEnabled = false),
                initialBitrateBps = { SLOMO_PREVIEW_BITRATE_BPS },
                ownership = RecordingSessionOwnership.EXTERNALLY_OWNED,
            )
        core = fresh
        val cameraId = resolvedCameraId
        val previewSurface = lastPreviewSurface
        if (liveSession != null && cameraId != null && previewSurface != null && previewSurface.isValid && !closed) {
            val encoderSurface = fresh.prepareEncoderSurface()
            if (encoderSurface != null) {
                runCatching { liveSession.open(cameraId, encoderSurface, previewSurface) }
            }
        }
    }

    fun isClosed(): Boolean = closed

    fun deliverPendingError() {
        if (closed || executor.isShutdown) {
            pendingInitError = null
            return
        }
        val message = pendingInitError ?: return
        pendingInitError = null
        Log.status("Camera2SloMoPreview", message)
        errorGate.report(message)
    }

    fun close() {
        if (!closedFlag.compareAndSet(false, true)) return
        val s = session
        session = null
        val liveCore = core
        core = null
        if (s != null) {
            s.closeAndShutdown { runCatching { liveCore?.release() } }
        } else {
            runCatching { liveCore?.release() }
            executor.shutdown()
        }
    }

    private companion object {
        const val SLOMO_PREVIEW_BITRATE_BPS = 20_000_000
        const val EOS_STOP_WAIT_MS = 500L
    }
}
