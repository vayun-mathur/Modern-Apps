package com.vayunmathur.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import com.vayunmathur.launcher.domain.WearFlashlightMode
import com.vayunmathur.launcher.domain.toggleWearFlashlightMode

/**
 * Our own screen flashlight: full-screen light at max brightness.
 * Double-tap toggles white/red (stock behaviour); Back or the activity
 * timeout turns it off. No camera LED is assumed — Pixel Watch exposes
 * no FEATURE_CAMERA_FLASH, so the screen is the light source.
 */
@Composable
fun WearFlashlightScreen() {
    var mode by remember { mutableStateOf(WearFlashlightMode.WHITE) }
    Box(
        Modifier
            .fillMaxSize()
            .background(if (mode == WearFlashlightMode.WHITE) Color.White else Color.Red)
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { mode = toggleWearFlashlightMode(mode) })
            },
    )
}
