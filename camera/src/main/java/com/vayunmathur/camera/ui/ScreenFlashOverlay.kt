package com.vayunmathur.camera.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/**
 * Full-screen white illumination overlay for front-camera screen flash.
 *
 * While [active] is true, paints a pure-white overlay over the camera UI and
 * temporarily raises the hosting window's `screenBrightness` to full (`1.0f`),
 * restoring the previous brightness value as soon as [active] clears or this
 * composable leaves composition.
 */
@Composable
internal fun ScreenFlashOverlay(
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    DisposableEffect(active, context) {
        val window = context.findActivity()?.window
        val previousBrightness =
            if (active && window != null) {
                val attrs = window.attributes
                val saved = attrs.screenBrightness
                attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
                window.attributes = attrs
                saved
            } else {
                null
            }
        onDispose {
            if (previousBrightness != null && window != null) {
                val attrs = window.attributes
                attrs.screenBrightness = previousBrightness
                window.attributes = attrs
            }
        }
    }
    if (active) {
        Box(modifier.fillMaxSize().background(Color.White))
    }
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
