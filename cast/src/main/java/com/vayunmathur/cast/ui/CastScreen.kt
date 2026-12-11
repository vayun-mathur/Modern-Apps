package com.vayunmathur.cast.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.vayunmathur.cast.data.CastPrefs
import com.vayunmathur.cast.platform.CastConnection
import com.vayunmathur.cast.platform.CastViewModel
import com.vayunmathur.library.log.Log

private const val TAG = "CastScreen"

/** Everything the app has to offer, on one screen. */
@Composable
fun CastScreen(viewModel: CastViewModel) {
    val state by viewModel.uiState.collectAsState()
    // Asked for plainly and never insisted on: without it the session still works, it just
    // loses the notification that is the only way to stop mirroring from outside the app.
    val notifications =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { }
    // Contextual ask (todo/files pattern), not on first frame: only at the
    // first cast attempt — once a connection is being attempted, the session
    // notification (the way to stop mirroring from outside the app) becomes
    // relevant. Ask once and persist that we asked through CastPrefs.
    val context = LocalContext.current
    LaunchedEffect(state.connection) {
        val activeAttempt =
            state.connection == CastConnection.Connecting ||
                state.connection == CastConnection.AwaitingCode ||
                state.connection == CastConnection.Connected
        if (activeAttempt && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!CastPrefs.hasAskedNotifications(context)) {
                CastPrefs.markNotificationsAsked(context)
                if (ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    try {
                        notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } catch (e: ActivityNotFoundException) {
                        Log.status(TAG, "notification permission launcher unavailable", e)
                    }
                }
            }
        }
    }
    CastContent(state = state, actions = viewModel)
}
