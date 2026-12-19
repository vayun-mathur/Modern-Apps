package com.vayunmathur.watch.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.library.wearlink.conduit.ConduitRuntime

/** Status screen: link state, registered apps and per-app traffic on the watch. */
@Composable
fun WatchWearStatusScreen(onOpenFaces: () -> Unit = {}) {
    val snapshot by ConduitRuntime.state.collectAsState()
    WatchWearStatusContent(
        snapshot = snapshot,
        onOpenFaces = onOpenFaces,
    )
}
