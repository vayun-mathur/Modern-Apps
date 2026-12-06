package com.vayunmathur.watch.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.library.wearlink.conduit.ConduitRuntime

/** Status screen: link state, registered apps, per-app traffic, permission action. */
@Composable
fun WatchStatusScreen(
    onGrantPermission: () -> Unit,
    onOpenMedia: () -> Unit = {},
    onOpenFaces: () -> Unit = {},
) {
    val snapshot by ConduitRuntime.state.collectAsState()
    WatchStatusContent(
        snapshot = snapshot,
        onGrantPermission = onGrantPermission,
        onOpenMedia = onOpenMedia,
        onOpenFaces = onOpenFaces,
    )
}
