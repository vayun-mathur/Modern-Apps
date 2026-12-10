package com.vayunmathur.watch.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.wearlink.WearLinkPermissions
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitRuntime

/** Status screen: link state, registered apps, per-app traffic, permission action. */
@Composable
fun WatchStatusScreen(
    onGrantPermission: () -> Unit,
    onOpenMedia: () -> Unit = {},
    onOpenFaces: () -> Unit = {},
) {
    val context = LocalContext.current
    val snapshot by ConduitRuntime.state.collectAsState()
    val effectiveSnapshot =
        if (
            !WearLinkPermissions.isGranted(context) &&
            snapshot.linkState == ConduitProtocol.STATUS_STOPPED
        ) {
            snapshot.copy(linkState = ConduitProtocol.STATUS_PERMISSION_MISSING)
        } else {
            snapshot
        }
    WatchStatusContent(
        snapshot = effectiveSnapshot,
        onGrantPermission = onGrantPermission,
        onOpenMedia = onOpenMedia,
        onOpenFaces = onOpenFaces,
    )
}
