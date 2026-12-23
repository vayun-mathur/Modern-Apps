package com.vayunmathur.camera.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import com.vayunmathur.library.ui.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

/** How long the viewfinder stays solid black after the sensor starts exposing a still. */
internal const val FLASH_HOLD_MS = 320L

/** Peak opacity of the black capture overlay over the viewfinder. */
internal const val FLASH_ALPHA = 1f

/** Duration of the fade-out back to the live viewfinder after the black hold completes. */
internal const val FLASH_FADE_OUT_MS = 120

/**
 * Briefly blacks out the viewfinder each time [captureEvents] fires (Camera2 onCaptureStarted),
 * the stock-camera cue that the picture was taken at that moment. The shutter no longer stays
 * pressed until the Motion Photo clip is saved (#914), so this is the "got it" signal.
 *
 * Snaps immediately to [FLASH_ALPHA] and holds for [FLASH_HOLD_MS] (>= 300 ms) so the black
 * shutter blink is clearly visible instead of reversing mid-ramp, then fades cleanly back out
 * over [FLASH_FADE_OUT_MS].
 */
@Composable
internal fun CaptureFlashOverlay(captureEvents: Flow<Unit>, modifier: Modifier = Modifier) {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(captureEvents) {
        captureEvents.collectLatest {
            alpha.snapTo(FLASH_ALPHA)
            delay(FLASH_HOLD_MS)
            alpha.animateTo(0f, animationSpec = Motion.over(FLASH_FADE_OUT_MS))
        }
    }
    if (alpha.value > 0f) {
        Box(modifier.graphicsLayer { this.alpha = alpha.value }.background(Color.Black))
    }
}
