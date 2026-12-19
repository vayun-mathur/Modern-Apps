package com.vayunmathur.camera.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.camera.R
import com.vayunmathur.camera.data.WearCameraStore
import com.vayunmathur.camera.domain.WEAR_MODE_PHOTO
import com.vayunmathur.camera.domain.WEAR_MODE_PORTRAIT
import com.vayunmathur.camera.domain.WEAR_MODE_VIDEO
import com.vayunmathur.camera.domain.WearCaptureTheme
import com.vayunmathur.camera.domain.wearCaptureButtonSpec
import com.vayunmathur.camera.domain.wearCaptureOp
import com.vayunmathur.camera.domain.wearEffectiveState
import com.vayunmathur.camera.domain.wearSetModeOp
import com.vayunmathur.camera.domain.wearShouldResetToPhotoOnEntry
import com.vayunmathur.camera.domain.wearSwipeTargetMode
import com.vayunmathur.camera.sync.WearLinkBridge
import com.vayunmathur.library.ui.IconCamera
import com.vayunmathur.library.ui.IconStop
import com.vayunmathur.library.ui.IconVideoCamera
import com.vayunmathur.library.wearlink.camera.WearCameraState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

private const val SWIPE_THRESHOLD_DP = 44f
private const val LEFT_EDGE_EXCLUSION_DP = 24f
private const val OPTIMISTIC_MODE_TIMEOUT_MS = 1_500L
private const val MODE_PILL_BG_ALPHA = 0.55f
private const val MODE_ACTIVE_BG_ALPHA = 0.22f
private const val MODE_INACTIVE_TEXT_ALPHA = 0.55f

/**
 * Watch viewfinder screen while the phone Camera app is open: full-bleed live
 * preview, a compact Portrait/Photo/Video pill switched via horizontal swipe
 * (always starting in Photo unless already recording/capturing), and one
 * mode-themed capture button. Streams only while STARTED.
 */
@Composable
fun WearViewfinderScreen(store: WearCameraStore) {
    val context = LocalContext.current
    val view = LocalView.current
    val haptic = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val connected by store.linkConnected.collectAsState()
    val state by store.state.collectAsState()
    val rotation by store.previewRotation.collectAsState()
    var decoded by remember(store) { mutableStateOf<Bitmap?>(null) }
    var pendingMode by remember(store) {
        mutableStateOf(
            if (wearShouldResetToPhotoOnEntry(store.linkConnected.value, store.state.value)) {
                WEAR_MODE_PHOTO
            } else {
                null
            },
        )
    }
    var initialPhotoResetDone by remember(store) { mutableStateOf(false) }

    LaunchedEffect(store, connected, state.phoneOpen) {
        if (!initialPhotoResetDone && connected && state.phoneOpen) {
            initialPhotoResetDone = true
            if (wearShouldResetToPhotoOnEntry(connected, state)) {
                pendingMode = WEAR_MODE_PHOTO
                WearLinkBridge.sendOpAsync(context, wearSetModeOp(WEAR_MODE_PHOTO))
            }
        }
    }
    LaunchedEffect(state.mode, state.recording, state.capturing) {
        if (pendingMode == state.mode || state.recording || state.capturing) pendingMode = null
    }
    LaunchedEffect(pendingMode) {
        if (pendingMode != null) {
            delay(OPTIMISTIC_MODE_TIMEOUT_MS)
            pendingMode = null
        }
    }
    val effectiveState = wearEffectiveState(state, pendingMode)

    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }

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
        val decodeOptions = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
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
        state = effectiveState,
        bitmap = decoded,
        rotation = rotation,
        onCapture = { WearLinkBridge.sendOpAsync(context, wearCaptureOp(effectiveState)) },
        onSelectMode = { targetMode ->
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            pendingMode = targetMode
            WearLinkBridge.sendOpAsync(context, wearSetModeOp(targetMode))
        },
    )
}

/**
 * Stateless viewfinder behind [WearViewfinderScreen]. Horizontal swipes switch
 * across Portrait, Photo, and Video while leaving rightward swipes on Portrait
 * and left-edge swipes unconsumed so Wear OS swipe-to-dismiss works naturally.
 */
@Composable
internal fun WearViewfinderContent(
    state: WearCameraState,
    bitmap: Bitmap?,
    rotation: Int,
    onCapture: () -> Unit,
    onSelectMode: (String) -> Unit = {},
) {
    val spec = wearCaptureButtonSpec(state)
    val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }
    val currentState by rememberUpdatedState(state)
    val currentOnSelectMode by rememberUpdatedState(onSelectMode)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .wearModeSwipeGesture({ currentState }, { currentOnSelectMode(it) }),
    ) {
        if (imageBitmap != null) {
            Image(
                bitmap = imageBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().rotate(rotation.toFloat()),
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp),
        ) {
            if (!state.recording) {
                WearModePill(activeMode = state.mode)
            }
            Button(
                onClick = onCapture,
                colors = when (spec.theme) {
                    WearCaptureTheme.Photo -> ButtonDefaults.primaryButtonColors()
                    WearCaptureTheme.Portrait -> ButtonDefaults.secondaryButtonColors()
                    WearCaptureTheme.Video, WearCaptureTheme.Recording ->
                        ButtonDefaults.buttonColors(
                            backgroundColor = MaterialTheme.colors.error,
                            contentColor = Color.White,
                        )
                },
                modifier = Modifier.size(56.dp),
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
}

@Composable
private fun WearModePill(activeMode: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .background(Color.Black.copy(alpha = MODE_PILL_BG_ALPHA), CircleShape)
            .padding(2.dp),
    ) {
        WearModePillItem(label = stringResource(R.string.mode_portrait), selected = activeMode == WEAR_MODE_PORTRAIT)
        WearModePillItem(label = stringResource(R.string.mode_photo), selected = activeMode == WEAR_MODE_PHOTO)
        WearModePillItem(label = stringResource(R.string.mode_video), selected = activeMode == WEAR_MODE_VIDEO)
    }
}

@Composable
private fun WearModePillItem(label: String, selected: Boolean) {
    Box(
        modifier = Modifier
            .background(
                if (selected) Color.White.copy(alpha = MODE_ACTIVE_BG_ALPHA) else Color.Transparent,
                CircleShape,
            )
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.caption3,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) Color.White else Color.White.copy(alpha = MODE_INACTIVE_TEXT_ALPHA),
            maxLines = 1,
        )
    }
}

/**
 * Horizontal Portrait/Photo/Video swipe gesture keyed on `Unit` (never
 * interrupted by live-frame recompositions). Rightward swipes on Portrait,
 * left-edge rightward swipes, and swipes during recording/capture stay
 * unconsumed for Wear OS `SwipeToDismissBox`.
 */
private fun Modifier.wearModeSwipeGesture(
    stateProvider: () -> WearCameraState,
    onSelectMode: (String) -> Unit,
): Modifier = pointerInput(Unit) {
    val swipeThresholdPx = SWIPE_THRESHOLD_DP.dp.toPx()
    val leftEdgeExclusionPx = LEFT_EDGE_EXCLUSION_DP.dp.toPx()
    val touchSlop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val downX = down.position.x
        var totalDx = 0f
        var totalDy = 0f
        var horizontalLocked = false
        var lockedSwipeLeft = false
        var gestureIgnored = false
        var targetMode: String? = null

        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) {
                if (horizontalLocked && targetMode != null) {
                    change.consume()
                    val committed = if (lockedSwipeLeft) {
                        totalDx <= -swipeThresholdPx
                    } else {
                        totalDx >= swipeThresholdPx
                    }
                    if (committed) onSelectMode(targetMode)
                }
                break
            }
            if (gestureIgnored) continue

            val delta = change.positionChange()
            totalDx += delta.x
            totalDy += delta.y

            if (!horizontalLocked) {
                val absDx = abs(totalDx)
                val absDy = abs(totalDy)
                if (absDy > touchSlop && absDy > absDx) {
                    gestureIgnored = true
                    continue
                }
                if (absDx > touchSlop && absDx > absDy) {
                    val swipeLeft = totalDx < 0f
                    if (!swipeLeft && downX < leftEdgeExclusionPx) {
                        gestureIgnored = true
                        continue
                    }
                    val candidate = wearSwipeTargetMode(stateProvider(), swipeLeft = swipeLeft)
                    if (candidate == null) {
                        gestureIgnored = true
                        continue
                    }
                    horizontalLocked = true
                    lockedSwipeLeft = swipeLeft
                    targetMode = candidate
                    change.consume()
                }
            } else {
                change.consume()
            }
        }
    }
}
