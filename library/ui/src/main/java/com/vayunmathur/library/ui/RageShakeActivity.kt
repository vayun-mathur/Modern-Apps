package com.vayunmathur.library.ui

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.vayunmathur.library.rageshake.RageShakeDialog
import com.vayunmathur.library.rageshake.ShakeSensor

/**
 * Shake-to-report for the activities that do not use the shared
 * `MaActivity` shell (today only Voxels' menu and game activities): adds a
 * [ComposeView] overlay hosting just the rageshake dialog (from
 * `:library:rageshake`, this module's implementation dependency) to the
 * content view and samples the accelerometer while resumed, exactly like
 * [RageShakeHost] does inside the shell. Call once from `onCreate`.
 */
fun ComponentActivity.installRageShakeOverlay() {
    var showDialog by mutableStateOf(false)
    val sensor = ShakeSensor(applicationContext) { showDialog = true }
    lifecycle.addObserver(
        LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> sensor.start()
                Lifecycle.Event.ON_PAUSE -> sensor.stop()
                Lifecycle.Event.ON_DESTROY -> sensor.stop()
                else -> Unit
            }
        },
    )
    val overlay =
        ComposeView(this).apply {
            layoutParams =
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            setContent {
                DynamicTheme {
                    if (showDialog) {
                        RageShakeDialog(onDismiss = { showDialog = false })
                    }
                }
            }
        }
    // Posted: callers invoke this before their own `setContent`, whose
    // `setContentView` would otherwise replace the overlay again.
    window.decorView.post {
        if (!isDestroyed) addContentView(overlay, overlay.layoutParams)
    }
}
