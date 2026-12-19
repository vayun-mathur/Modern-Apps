package com.vayunmathur.camera.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import com.vayunmathur.camera.data.WearCameraStore
import com.vayunmathur.camera.domain.WearCaptureTheme
import com.vayunmathur.camera.domain.wearCaptureButtonSpec
import com.vayunmathur.camera.domain.wearCaptureOp
import com.vayunmathur.camera.sync.WearLinkBridge
import com.vayunmathur.library.ui.IconCamera
import com.vayunmathur.library.ui.IconStop
import com.vayunmathur.library.ui.IconVideoCamera
import com.vayunmathur.library.wearlink.camera.WearCameraState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext

/**
 * The watch's only screen while the phone Camera app is open: the live
 * viewfinder streamed from the phone camera plus one small capture
 * button — no other controls. The button's theme and icon follow the
 * mode selected on the phone (see `wearCaptureButtonSpec`), and tapping
 * it sends the capture handoff the phone executes in that mode. The
 * stream runs only while this screen is visible and STARTED.
 */
@Composable
fun WearViewfinderScreen(store: WearCameraStore) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val connected by store.linkConnected.collectAsState()
    val state by store.state.collectAsState()
    val rotation by store.previewRotation.collectAsState()
    var decoded by remember(store) { mutableStateOf<Bitmap?>(null) }

    // Keep the watch display awake while framing a live viewfinder.
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }

    // Stream only while the activity is STARTED (stops on onStop / dispose).
    LaunchedEffect(lifecycleOwner, connected, state.phoneOpen) {
        if (!connected || !state.phoneOpen) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            WearLinkBridge.startPreview(context)
            try {
                awaitCancellation()
            } finally {
                WearLinkBridge.stopPreview(context)
            }
        }
    }

    // Decode latest JPEG frame off the main thread in RGB_565 (half the memory
    // and GPU upload bandwidth of ARGB_8888, one recomposition per frame).
    LaunchedEffect(store) {
        val decodeOptions = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        store.previewJpeg.collect { bytes ->
            decoded = if (bytes == null) {
                null
            } else {
                withContext(Dispatchers.Default) {
                    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions) }.getOrNull()
                }
            }
        }
    }
    WearViewfinderContent(
        state = state,
        bitmap = decoded,
        rotation = rotation,
        onCapture = { WearLinkBridge.sendOpAsync(context, wearCaptureOp(state)) },
    )
}

/**
 * Stateless viewfinder behind [WearViewfinderScreen]: the mirrored phone
 * state and the decoded frame are parameters, so previews render with no
 * phone. Only the frame and the one capture button are composed —
 * nothing else. A null frame is the brief moment before the first frame
 * of a live stream (routing falls back to the open-on-phone screen when
 * frames do not arrive, see `wearWatchScreen`), so it renders as an
 * empty viewfinder, never as a waiting message.
 */
@Composable
internal fun WearViewfinderContent(
    state: WearCameraState,
    bitmap: Bitmap?,
    rotation: Int,
    onCapture: () -> Unit,
) {
    val spec = wearCaptureButtonSpec(state)
    val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }
    Box(modifier = Modifier.fillMaxSize()) {
        if (imageBitmap != null) {
            Image(
                bitmap = imageBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().rotate(rotation.toFloat()),
            )
        }

        // Small capture button, lifted 24dp so the round bezel never
        // clips it. Its colours/icon are the phone mode's theme: still
        // modes use the theme's primary/secondary, video modes the error
        // (record) colour with white content, and recording shows stop.
        Button(
            onClick = onCapture,
            colors =
                when (spec.theme) {
                    WearCaptureTheme.Photo -> ButtonDefaults.primaryButtonColors()
                    WearCaptureTheme.Portrait -> ButtonDefaults.secondaryButtonColors()
                    WearCaptureTheme.Video, WearCaptureTheme.Recording ->
                        ButtonDefaults.buttonColors(
                            backgroundColor = MaterialTheme.colors.error,
                            contentColor = Color.White,
                        )
                },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp).size(56.dp),
        ) {
            val iconTint = LocalContentColor.current
            when (spec.theme) {
                WearCaptureTheme.Recording -> IconStop(tint = iconTint)
                WearCaptureTheme.Video -> IconVideoCamera(tint = iconTint)
                WearCaptureTheme.Photo, WearCaptureTheme.Portrait -> IconCamera(tint = iconTint)
            }
        }
    }
}
