package com.vayunmathur.camera.ui

import android.content.Context
import android.graphics.Bitmap
import android.hardware.camera2.CameraManager
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.vayunmathur.camera.domain.LensFacing
import com.vayunmathur.camera.domain.previewDimensions
import com.vayunmathur.camera.platform.camera2.AndroidCamera2Driver
import com.vayunmathur.camera.platform.camera2.Camera2Executor
import com.vayunmathur.camera.platform.camera2.Camera2ExtensionProbe
import com.vayunmathur.camera.platform.camera2.Camera2ExtensionSession
import com.vayunmathur.camera.platform.camera2.Camera2IdResolution
import com.vayunmathur.camera.platform.camera2.Camera2IdResolver
import com.vayunmathur.camera.platform.camera2.CharacteristicsFacade
import com.vayunmathur.camera.platform.camera2.FrameSize
import com.vayunmathur.camera.platform.camera2.LensCharacteristicsSnapshot
import com.vayunmathur.camera.platform.camera2.OnceErrorReporter
import com.vayunmathur.camera.platform.camera2.PreviewSurfaceBridge
import com.vayunmathur.camera.platform.camera2.PreviewSurfaceEvent
import com.vayunmathur.camera.platform.camera2.StillResolutionTarget
import com.vayunmathur.camera.platform.camera2.StreamSelection
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Camera2 NIGHT-extension viewfinder: a `TextureView` feeding a
 * [Camera2ExtensionSession], built off-main on `Dispatchers.Default` and
 * applying [PreviewSurfaceBridge.setPreviewStream] so preview geometry stays
 * properly aspect-matched without stretching.
 */
@Composable
internal fun Camera2NightPreview(
    cameraId: String,
    lensFacing: LensFacing?,
    onSessionChanged: (Camera2ExtensionSession?) -> Unit = {},
    onError: (String) -> Unit = {},
    wearPreviewActive: Boolean = false,
    onWearPreviewBitmap: ((Bitmap, Int) -> Unit)? = null,
    stillResolution: StillResolutionTarget = StillResolutionTarget(),
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val sessionHolder =
        remember(cameraId, lensFacing, stillResolution) {
            Camera2NightPreviewSession(context, lensFacing, onError, stillResolution)
        }
    var session by remember(sessionHolder) { mutableStateOf<Camera2ExtensionSession?>(null) }
    var textureView by remember { mutableStateOf<TextureView?>(null) }

    DisposableEffect(sessionHolder) {
        onDispose {
            onSessionChanged(null)
            sessionHolder.close()
        }
    }
    LaunchedEffect(sessionHolder) {
        sessionHolder.build()
        if (sessionHolder.isClosed()) return@LaunchedEffect
        session = sessionHolder.session
        if (session != null) onSessionChanged(session)
        sessionHolder.deliverPendingError()
    }
    LaunchedEffect(textureView, wearPreviewActive, onWearPreviewBitmap) {
        val view = textureView ?: return@LaunchedEffect
        val sink = onWearPreviewBitmap ?: return@LaunchedEffect
        if (!wearPreviewActive) return@LaunchedEffect
        while (true) {
            if (view.isAvailable && view.width > 0 && view.height > 0) {
                val (w, h) = previewDimensions(view.width, view.height)
                val bmp = runCatching { view.getBitmap(w, h) }.getOrNull()
                if (bmp != null) sink(bmp, 0)
            }
            delay(WEAR_NIGHT_PREVIEW_POLL_MS)
        }
    }

    val liveSession = session
    if (liveSession == null) {
        Box(modifier = modifier.background(Color.Black))
        return
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).also { view ->
                textureView = view
                if (!sessionHolder.isClosed()) {
                    sessionHolder.executor.runIfAlive {
                        liveSession.setDisplayRotationDegrees((view.display?.rotation ?: 0) * 90)
                    }
                }
                sessionHolder.bridge.attachTo(view)
            }
        },
        modifier = modifier,
    )
}

private const val WEAR_NIGHT_PREVIEW_POLL_MS = 50L

/** Off-main builder + bridge + extension session holder; built once, closed once. */
private class Camera2NightPreviewSession(
    private val context: Context,
    private val lensFacing: LensFacing?,
    onError: (String) -> Unit = {},
    private val stillResolution: StillResolutionTarget = StillResolutionTarget(),
) {
    val executor = Camera2Executor("Camera2NightPreview-${lensFacing?.name ?: "unknown"}")

    @Volatile
    var session: Camera2ExtensionSession? = null
        private set

    @Volatile
    private var resolvedCameraId: String? = null

    @Volatile
    private var facadeSnapshot: LensCharacteristicsSnapshot? = null

    private val closedFlag = AtomicBoolean(false)
    private val closed: Boolean get() = closedFlag.get()

    private val errorGate = OnceErrorReporter(onError)

    @Volatile
    private var pendingInitError: String? = null

    val bridge: PreviewSurfaceBridge =
        PreviewSurfaceBridge { event ->
            if (closed || executor.isShutdown) return@PreviewSurfaceBridge
            val liveSession = session
            val liveCameraId = resolvedCameraId
            if (liveSession == null || liveCameraId == null) return@PreviewSurfaceBridge
            when (event) {
                is PreviewSurfaceEvent.Available -> {
                    val requested = FrameSize(event.width, event.height)
                    pinPreviewStream(requested)
                    executor.runIfAlive { liveSession.open(liveCameraId, event.surface, requested) }
                }
                is PreviewSurfaceEvent.SizeChanged -> {
                    val requested = FrameSize(event.width, event.height)
                    pinPreviewStream(requested)
                    executor.runIfAlive {
                        liveSession.close()
                        liveSession.open(liveCameraId, event.surface, requested)
                    }
                }
                is PreviewSurfaceEvent.Destroyed -> executor.runIfAlive { liveSession.close() }
            }
        }

    private fun pinPreviewStream(requested: FrameSize) {
        val snapshot = facadeSnapshot ?: return
        val probe = Camera2ExtensionProbe.probeNight(snapshot)
        if (!probe.usable) return
        val previewSizes =
            snapshot
                .extensionSupportFor(probe.mode)
                ?.previewSizes
                .orEmpty()
                .map { FrameSize.from(it) }
                .distinct()
        val selected =
            StreamSelection.selectPreviewSizeForView(
                requested,
                previewSizes,
                snapshot.sensorOrientationDegrees,
                bridge.displayRotationDegrees,
                snapshot.lensFacing,
            ) ?: return
        bridge.setPreviewStream(selected, snapshot.sensorOrientationDegrees, lensFacing)
    }

    suspend fun build() {
        if (session != null || closed || executor.isShutdown) return
        var built: Camera2ExtensionSession? = null
        try {
            withContext(Dispatchers.Default) {
                if (closed || executor.isShutdown) return@withContext
                val manager = context.getSystemService(CameraManager::class.java)
                if (manager == null) {
                    pendingInitError = "Camera2 night preview init failed for facing $lensFacing: no CameraManager"
                    return@withContext
                }
                when (
                    val resolution =
                        Camera2IdResolver.resolve(
                            lensFacing,
                            CharacteristicsFacade.cameraIdFacings(manager),
                        )
                ) {
                    is Camera2IdResolution.Unavailable -> pendingInitError = resolution.reason
                    is Camera2IdResolution.Resolved -> {
                        if (closed || executor.isShutdown) return@withContext
                        resolvedCameraId = resolution.cameraId
                        val facade = CharacteristicsFacade.tryFromCameraManager(manager, resolution.cameraId)
                        if (facade == null) {
                            pendingInitError =
                                "Camera2 night preview init failed: getCameraCharacteristics failed for ${resolution.cameraId}"
                            return@withContext
                        }
                        if (closed || executor.isShutdown) return@withContext
                        facadeSnapshot = facade.snapshot
                        val driverHandler = executor.handlerOrNull() ?: return@withContext
                        val driver = AndroidCamera2Driver(manager, driverHandler)
                        built =
                            Camera2ExtensionSession(
                                driver = driver,
                                executor = executor,
                                snapshot = facade.snapshot,
                                stillResolution = stillResolution,
                                listener =
                                    object : Camera2ExtensionSession.Listener {
                                        override fun onStreaming(
                                            probe: com.vayunmathur.camera.platform.camera2.ExtensionProbeResult,
                                        ) {
                                            session?.currentPreviewSize()?.let { size ->
                                                bridge.setPreviewStream(
                                                    size,
                                                    facade.snapshot.sensorOrientationDegrees,
                                                    lensFacing,
                                                )
                                            }
                                        }

                                        override fun onError(message: String) {
                                            Log.status("Camera2NightPreview", message)
                                            errorGate.report(message)
                                        }
                                    },
                            )
                    }
                }
            }
        } catch (e: CancellationException) {
            runCatching { built?.close() }
            throw e
        } catch (e: RuntimeException) {
            pendingInitError = "Camera2 night preview init failed for facing $lensFacing: ${e.message}"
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

    fun isClosed(): Boolean = closed

    fun deliverPendingError() {
        if (closed || executor.isShutdown) {
            pendingInitError = null
            return
        }
        val message = pendingInitError ?: return
        pendingInitError = null
        Log.status("Camera2NightPreview", message)
        errorGate.report(message)
    }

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
}
