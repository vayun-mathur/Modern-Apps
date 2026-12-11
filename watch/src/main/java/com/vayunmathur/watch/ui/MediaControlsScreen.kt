package com.vayunmathur.watch.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.watch.R
import com.vayunmathur.watch.service.MediaSessionBridge

private const val TAG = "MediaControlsScreen"

/** Phone media-controls destination: grant state plus the sessions the watch can control. */
@Composable
fun MediaControlsScreen(onNavigateBack: (() -> Unit)? = null) {
    val state by MediaSessionBridge.state.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val messenger = rememberMessenger()
    val unavailableText = stringResource(R.string.media_listener_settings_unavailable)

    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    MediaSessionBridge.refresh()
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    MediaControlsContent(
        state = state,
        onGrantListener = {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.onFailure { err ->
                Log.status(TAG, "notification listener settings launch failed: ${err.message}")
                messenger.show(unavailableText)
            }
        },
        onNavigateBack = onNavigateBack,
    )
}
