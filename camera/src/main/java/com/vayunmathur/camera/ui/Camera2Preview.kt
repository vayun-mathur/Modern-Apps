package com.vayunmathur.camera.ui

import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.camera.domain.FlashSetting
import com.vayunmathur.camera.domain.LensFacing
import com.vayunmathur.camera.platform.camera2.AnalysisConsumer
import com.vayunmathur.camera.platform.camera2.Camera2Session
import com.vayunmathur.camera.platform.camera2.StillResolutionTarget
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Short HAL settle pause before reopening a degraded output profile. */
private const val PROFILE_REBUILD_DELAY_MS = 300L

/**
 * Primary Camera2 viewfinder: a `TextureView` feeding a [Camera2Session].
 *
 * The session holder is keyed on [lensFacing] so background lens enrichment
 * never rebuilds the live session, and built off-main on `Dispatchers.Default`
 * so HAL binder IPC never blocks composition.
 */
@Composable
internal fun Camera2Preview(
    cameraId: String,
    lensFacing: LensFacing?,
    zoomRatio: Float,
    torchOn: Boolean,
    exposureCompEv: Float,
    flashSetting: FlashSetting = FlashSetting.OFF,
    onSessionChanged: (Camera2Session?) -> Unit = {},
    onError: (String) -> Unit = {},
    onBindRequested: () -> Unit = {},
    analysisConsumer: AnalysisConsumer? = null,
    stillResolution: StillResolutionTarget = StillResolutionTarget(),
    rawRingEnabled: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val sessionHolder =
        remember(lensFacing, stillResolution, rawRingEnabled) {
            Camera2PreviewSession(
                context = context,
                lensFacing = lensFacing,
                onError = onError,
                analysisConsumer = analysisConsumer,
                stillResolution = stillResolution,
                rawRingEnabled = rawRingEnabled,
            )
        }
    var session by remember(sessionHolder) { mutableStateOf<Camera2Session?>(null) }
    val rebuildScope = rememberCoroutineScope()
    sessionHolder.rebuildHandler = {
        rebuildScope.launch {
            delay(PROFILE_REBUILD_DELAY_MS)
            if (sessionHolder.isClosedForRebuild()) return@launch
            val rebuilt = sessionHolder.rebuildNext()
            if (sessionHolder.isClosedForRebuild()) return@launch
            session = rebuilt
            if (rebuilt != null) onSessionChanged(rebuilt)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, sessionHolder) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    rebuildScope.launch {
                        if (sessionHolder.isClosedForRebuild()) return@launch
                        val resumed = sessionHolder.onCleanResume()
                        if (sessionHolder.isClosedForRebuild()) return@launch
                        if (resumed != null && resumed !== session) {
                            session = resumed
                            onSessionChanged(resumed)
                        }
                    }
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(sessionHolder) {
        onDispose {
            onSessionChanged(null)
            sessionHolder.close()
        }
    }
    LaunchedEffect(sessionHolder) {
        onBindRequested()
        sessionHolder.build()
        if (sessionHolder.isClosedForRebuild()) return@LaunchedEffect
        session = sessionHolder.session
        if (session != null) onSessionChanged(session)
        sessionHolder.deliverPendingError()
    }
    LaunchedEffect(session, zoomRatio) {
        if (!sessionHolder.isClosedForRebuild()) sessionHolder.executor.runIfAlive { session?.setZoomRatio(zoomRatio) }
    }
    LaunchedEffect(session, torchOn) {
        if (!sessionHolder.isClosedForRebuild()) sessionHolder.executor.runIfAlive { session?.setTorch(torchOn) }
    }
    LaunchedEffect(session, exposureCompEv) {
        if (!sessionHolder.isClosedForRebuild()) {
            sessionHolder.executor.runIfAlive { session?.setExposureCompEv(exposureCompEv) }
        }
    }
    LaunchedEffect(session, flashSetting) {
        if (!sessionHolder.isClosedForRebuild()) {
            sessionHolder.executor.runIfAlive { session?.setFlashSetting(flashSetting) }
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
                if (!sessionHolder.isClosedForRebuild()) {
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
