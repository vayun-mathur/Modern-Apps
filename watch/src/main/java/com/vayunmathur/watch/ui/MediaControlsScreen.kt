package com.vayunmathur.watch.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.watch.service.MediaSessionBridge

/** Phone media-controls destination: grant state plus the sessions the watch can control. */
@Composable
fun MediaControlsScreen(onNavigateBack: (() -> Unit)? = null) {
    val state by MediaSessionBridge.state.collectAsState()
    val context = LocalContext.current
    MediaControlsContent(
        state = state,
        onGrantListener = {
            context.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        },
        onNavigateBack = onNavigateBack,
    )
}
