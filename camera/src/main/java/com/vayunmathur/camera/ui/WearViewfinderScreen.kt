package com.vayunmathur.camera.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.camera.R
import com.vayunmathur.camera.data.WearCameraStore
import com.vayunmathur.camera.domain.WearCaptureTheme
import com.vayunmathur.camera.domain.wearCaptureButtonSpec
import com.vayunmathur.camera.domain.wearCaptureOp
import com.vayunmathur.camera.sync.WearLinkBridge
import com.vayunmathur.library.ui.IconCamera
import com.vayunmathur.library.ui.IconStop
import com.vayunmathur.library.ui.IconVideoCamera
import com.vayunmathur.library.wearlink.camera.WearCameraState

/**
 * The watch's only screen while the phone Camera app is open: the live
 * viewfinder streamed from the phone camera plus one small capture
 * button — no other controls. The button's theme and icon follow the
 * mode selected on the phone (see `wearCaptureButtonSpec`), and tapping
 * it sends the capture handoff the phone executes in that mode. The
 * stream runs only while this screen is visible.
 */
@Composable
fun WearViewfinderScreen(store: WearCameraStore) {
    val context = LocalContext.current
    val connected by store.linkConnected.collectAsState()
    val state by store.state.collectAsState()
    val previewJpeg by store.previewJpeg.collectAsState()
    val rotation by store.previewRotation.collectAsState()

    DisposableEffect(connected, state.phoneOpen) {
        if (connected && state.phoneOpen) WearLinkBridge.startPreview(context)
        onDispose { WearLinkBridge.stopPreview(context) }
    }
    val decoded =
        remember(previewJpeg) {
            previewJpeg?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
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
 * state and the decoded frame (null while waiting) are parameters, so
 * previews render the waiting state with no phone. Only the frame and
 * the one capture button are composed — nothing else.
 */
@Composable
internal fun WearViewfinderContent(
    state: WearCameraState,
    bitmap: android.graphics.Bitmap?,
    rotation: Int,
    onCapture: () -> Unit,
) {
    val spec = wearCaptureButtonSpec(state)
    Box(modifier = Modifier.fillMaxSize()) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().rotate(rotation.toFloat()),
            )
        } else {
            Text(
                stringResource(R.string.wear_viewfinder_waiting),
                style = MaterialTheme.typography.body2,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 16.dp),
            )
        }

        // Small capture button, lifted 24dp so the round bezel never
        // clips it. Its colours/icon are the phone mode's theme: still
        // modes use the theme's primary/secondary, video modes the error
        // (record) colour, and recording shows the stop icon.
        Button(
            onClick = onCapture,
            colors =
                when (spec.theme) {
                    WearCaptureTheme.Photo -> ButtonDefaults.primaryButtonColors()
                    WearCaptureTheme.Portrait -> ButtonDefaults.secondaryButtonColors()
                    WearCaptureTheme.Video, WearCaptureTheme.Recording ->
                        ButtonDefaults.buttonColors(backgroundColor = MaterialTheme.colors.error)
                },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp).size(56.dp),
        ) {
            when (spec.theme) {
                WearCaptureTheme.Recording -> IconStop()
                WearCaptureTheme.Video -> IconVideoCamera()
                WearCaptureTheme.Photo, WearCaptureTheme.Portrait -> IconCamera()
            }
        }
    }
}
