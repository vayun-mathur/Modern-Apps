package com.vayunmathur.measure.ui.components

import android.content.Context
import android.util.Size
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.measure.R
import com.vayunmathur.measure.data.model.TrackingQuality
import com.vayunmathur.measure.platform.CameraIntrinsicsResolver
import com.vayunmathur.measure.platform.sensor.ImuRecorder
import com.vayunmathur.measure.platform.vio.VioEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Per-frame diagnostics: frame rate, camera/IMU clock skew, IMU rate, tracked feature
 * count, landmark count and scale confidence.
 */
typealias Diagnostics = (Double, Double, Double, Int, Int, Double) -> Unit

/** Analysis resolution: enough texture for tracking, cheap enough to run every frame. */
internal val ANALYSIS_SIZE = Size(640, 480)

private const val TAG = "MeasureCamera"

/**
 * Camera viewfinder plus the frame pump that drives the Rust VIO tracker.
 *
 * The analyser hands the Y plane straight to the engine. No Bitmap is
 * allocated and no colour conversion happens: tracking only needs
 * luminance, and an RGB conversion every frame would dominate the
 * pipeline's cost.
 */
@Composable
fun MeasureCamera(
    imuRecorder: ImuRecorder,
    onTrackingUpdate: (quality: TrackingQuality, hasPlane: Boolean) -> Unit,
    onEngineReady: (engine: VioEngine?) -> Unit,
    modifier: Modifier = Modifier,
    onDiagnostics: Diagnostics = { _, _, _, _, _, _ -> },
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val surfaceRequest = remember { MutableStateFlow<SurfaceRequest?>(null) }
    val surfaceReqState by surfaceRequest.collectAsState()
    val cameraErrorMessage = stringResource(R.string.ar_camera_error)

    val currentOnTrackingUpdate by rememberUpdatedState(onTrackingUpdate)
    val currentOnEngineReady by rememberUpdatedState(onEngineReady)
    val currentOnDiagnostics by rememberUpdatedState(onDiagnostics)

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val executor = Executors.newSingleThreadExecutor()
            var provider: ProcessCameraProvider? = null
            var analysisUseCase: ImageAnalysis? = null
            // The engine is created lazily on the first frame, with
            // intrinsics resolved for the size CameraX actually delivers
            // (see VioFrameAnalyzer): resolving for the requested size up
            // front silently miscalibrates every bearing when the delivered
            // size differs (different aspect = cropped principal point).
            var engine: VioEngine? = null
            val disposed = AtomicBoolean(false)
            try {
                provider = ProcessCameraProvider.awaitInstance(context)
                provider.unbindAll()

                val preview = Preview.Builder().build()
                preview.setSurfaceProvider { req -> surfaceRequest.value = req }

                val analysis =
                    ImageAnalysis
                        .Builder()
                        .setResolutionSelector(
                            ResolutionSelector
                                .Builder()
                                .setResolutionStrategy(
                                    ResolutionStrategy(
                                        ANALYSIS_SIZE,
                                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                                    ),
                                ).build(),
                        )
                        // Tracking must act on the newest frame; a backlog would feed the
                        // estimator stale motion and make it diverge.
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                        .build()
                        .also {
                            it.setAnalyzer(
                                executor,
                                VioFrameAnalyzer(
                                    engine = null,
                                    imuRecorder = imuRecorder,
                                    onTrackingUpdate = { q, hasPlane ->
                                        if (!disposed.get()) currentOnTrackingUpdate(q, hasPlane)
                                    },
                                    onDiagnostics = { fps, skew, imuHz, tracked, landmarks, confidence ->
                                        if (!disposed.get()) {
                                            currentOnDiagnostics(fps, skew, imuHz, tracked, landmarks, confidence)
                                        }
                                    },
                                    engineFactory = { size, rotation ->
                                        if (disposed.get()) null else createEngine(context, size, rotation)
                                    },
                                    onEngineCreated = { created ->
                                        if (disposed.get()) {
                                            created?.close()
                                        } else {
                                            engine = created
                                            currentOnEngineReady(created)
                                        }
                                    },
                                ),
                            )
                        }
                analysisUseCase = analysis

                // Without live IMU the visual tracker can never lock metric
                // scale. Report Limited (the flow's Scanning state) instead of
                // letting a refused high-rate registration crash the session.
                if (!imuRecorder.start()) {
                    currentOnTrackingUpdate(TrackingQuality.Limited, false)
                }
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                )
                awaitCancellation()
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                Log.error(TAG, "Failed to start AR camera session", expected)
                currentOnTrackingUpdate(TrackingQuality.Lost, false)
                AppMessages.show(cameraErrorMessage)
            } finally {
                disposed.set(true)
                imuRecorder.stop()
                analysisUseCase?.clearAnalyzer()
                runCatching { provider?.unbindAll() }
                    .onFailure { Log.debug(TAG, "Failed to unbind camera provider", it) }
                // Close the engine on the single-threaded analyzer executor so any
                // in-flight processFrame completes before the native handle is freed.
                runCatching { executor.execute { engine?.close() } }
                    .onFailure {
                        Log.debug(TAG, "Failed to schedule VIO engine close on executor; closing directly", it)
                        engine?.close()
                    }
                executor.shutdown()
                surfaceRequest.value = null
                currentOnEngineReady(null)
            }
        }
    }

    surfaceReqState?.let { req ->
        CameraXViewfinder(surfaceRequest = req, modifier = modifier.fillMaxSize())
    }
}

private fun createEngine(
    context: Context,
    actualSize: Size,
    rotationDegrees: Int,
): VioEngine? {
    if (!VioEngine.available) {
        Log.dev("MeasureCv", "engine NOT created: native unavailable")
        return null
    }
    val intr = CameraIntrinsicsResolver.resolve(context, actualSize)
    Log.dev(
        "MeasureCv",
        "engine create: actual=${actualSize.width}x${actualSize.height} " +
            "(requested ${ANALYSIS_SIZE.width}x${ANALYSIS_SIZE.height}) intrinsics=$intr " +
            "tsAlign=${CameraIntrinsicsResolver.timestampsAlignWithSensors(context)}",
    )
    if (intr == null) return null
    return VioEngine(intr, actualSize.width, actualSize.height, rotationDegrees)
}

internal class VioFrameAnalyzer(
    engine: VioEngine?,
    private val imuRecorder: ImuRecorder,
    private val onTrackingUpdate: (TrackingQuality, Boolean) -> Unit,
    private val onDiagnostics: Diagnostics,
    private val engineFactory: ((Size, Int) -> VioEngine?)? = null,
    private val onEngineCreated: (VioEngine?) -> Unit = {},
) : ImageAnalysis.Analyzer {
    private var engine: VioEngine? = engine
    private var engineCreationTried = false

    private var lastFrameNs = 0L
    private var frameIntervalNs = 0L
    private var frameCount = 0L

    override fun analyze(image: ImageProxy) {
        try {
            if (image.planes.isEmpty()) return
            frameCount++
            if (frameCount % LOG_EVERY_FRAMES == 1L) {
                Log.dev(
                    "MeasureCv",
                    "analyzer frame=$frameCount ${image.width}x${image.height} format=${image.format} " +
                        "rotation=${image.imageInfo.rotationDegrees} ts=${image.imageInfo.timestamp} " +
                        "rowStride=${image.planes[0].rowStride} pixelStride=${image.planes[0].pixelStride} " +
                        "engine=${engine != null} imuActive=${imuRecorder.isActive} imuHz=${imuRecorder.rateHz()}",
                )
            }
            if (engine == null && !engineCreationTried && engineFactory != null) {
                engineCreationTried = true
                engine =
                    engineFactory(
                        Size(image.width, image.height),
                        image.imageInfo.rotationDegrees,
                    )
                onEngineCreated(engine)
            }
            val eng = engine ?: return

            // Drain IMU first so every sample older than this frame is already queued,
            // which is what lets the engine align its scale windows.
            val imu = imuRecorder.drain()
            if (imu.isNotEmpty()) eng.pushImu(imu)

            val plane = image.planes[0]
            val tNs = image.imageInfo.timestamp
            // Hand the Y plane's direct buffer straight to the engine: it is
            // de-strided natively, with no per-frame Kotlin copy of the plane.
            // The image is only closed in the finally block, after this
            // synchronous call has returned.
            val result =
                eng.processFrame(
                    yPlane = plane.buffer,
                    width = image.width,
                    height = image.height,
                    rowStride = plane.rowStride,
                    timestampNs = tNs,
                )
            // Cap at Limited while the IMU is down: visual tracking may run,
            // but with no IMU windows the metric scale cannot lock, so Good
            // (the only state that allows placing anchors) must not be quoted.
            val quality =
                if (!imuRecorder.isActive && result.quality != TrackingQuality.Lost) {
                    TrackingQuality.Limited
                } else {
                    result.quality
                }
            onTrackingUpdate(quality, result.hasPlane)

            if (lastFrameNs != 0L) {
                frameIntervalNs = (frameIntervalNs * 3 + (tNs - lastFrameNs)) / 4
            }
            lastFrameNs = tNs
            val fps = if (frameIntervalNs > 0) 1e9 / frameIntervalNs else 0.0
            val skewMs = (tNs - imuRecorder.lastTimestampNs()) / 1e6
            onDiagnostics(
                fps,
                skewMs,
                imuRecorder.rateHz(),
                result.trackedFeatures,
                result.landmarkCount,
                result.scaleConfidence,
            )
        } finally {
            image.close()
        }
    }

    private companion object {
        const val LOG_EVERY_FRAMES = 60L
    }
}
