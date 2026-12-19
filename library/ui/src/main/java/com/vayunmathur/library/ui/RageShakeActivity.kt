package com.vayunmathur.library.ui

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import com.vayunmathur.library.rageshake.RageShakeHost

/**
 * Shake-to-report for activities that do not use the shared `MaActivity` shell
 * (today only Voxels' menu and game activities): adds a [ComposeView] overlay
 * hosting [RageShakeHost] so they get the exact same v2 rageshake flow.
 */
fun ComponentActivity.installRageShakeOverlay() {
    val overlay =
        ComposeView(this).apply {
            layoutParams =
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            setContent {
                DynamicTheme {
                    RageShakeHost {}
                }
            }
        }
    window.decorView.post {
        if (!isDestroyed) addContentView(overlay, overlay.layoutParams)
    }
}
