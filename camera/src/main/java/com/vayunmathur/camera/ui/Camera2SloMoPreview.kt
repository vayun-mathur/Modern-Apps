package com.vayunmathur.camera.ui

import android.graphics.Bitmap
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
import com.vayunmathur.camera.platform.camera2.Camera2HighSpeedSession
import kotlinx.coroutines.delay

/**
 * Camera2 slo-mo viewfinder (piece 4): a TextureView whose surface feeds
 * a [Camera2HighSpeedSession] as its preview target, alongside the shared
 * core's encoder surface. Mirrors [Camera2Preview]/[Camera2NightPreview].
 *
 * Composed only when `CameraScreenState.useCamera2SloMoPreview` selects
 * it — which requires the slo-mo gate, a high-speed selection, no latched
 * fallback, and `SloMoRecordingReadiness.recordingEngineReady`. That flag
 * is false until device verification (piece 6), so today this composable
 * is never composed live and SLOW_MO preview/recording stay on the
 * CameraX high-speed session exactly as before. The plumbing exists so
 * flipping readiness after verification needs no new surface code.
 *
 * [cameraId] is the bind identity only; the session opens the id
 * [Camera2IdResolver] maps from [lensFacing], never this value.
 */
@Composable
internal fun Camera2SloMoPreview(
    cameraId: String,
    lensFacing: LensFacing?,
    onSessionChanged: (Camera2HighSpeedSession?) -> Unit = {},
    onControlChanged: (com.vayunmathur.camera.platform.SloMoRecordingControl?) -> Unit = {},
    onError: (String) -> Unit = {},
    wearPreviewActive: Boolean = false,
    onWearPreviewBitmap: ((Bitmap, Int) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val sessionHolder =
        remember(lensFacing) {
            Camera2SloMoPreviewSession(context, lensFacing, onError)
        }
    var session by remember(sessionHolder) { mutableStateOf<Camera2HighSpeedSession?>(null) }
    var textureView by remember { mutableStateOf<TextureView?>(null) }

    DisposableEffect(sessionHolder) {
        onDispose {
            onControlChanged(null)
            onSessionChanged(null)
            sessionHolder.close()
        }
    }
    LaunchedEffect(sessionHolder) {
        sessionHolder.build()
        if (sessionHolder.isClosed()) return@LaunchedEffect
        session = sessionHolder.session
        if (session != null) {
            onSessionChanged(session)
            onControlChanged(sessionHolder.recordingControl())
        }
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
            delay(WEAR_SLOMO_PREVIEW_POLL_MS)
        }
    }

    if (session == null) {
        Box(modifier = modifier.background(Color.Black))
        return
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).also { view ->
                textureView = view
                sessionHolder.bridge.attachTo(view)
            }
        },
        modifier = modifier,
    )
}

private const val WEAR_SLOMO_PREVIEW_POLL_MS = 50L
