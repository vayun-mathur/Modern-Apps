package com.vayunmathur.watch.wear.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.wearlink.WearLinkPermissions
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitRuntime
import com.vayunmathur.watch.wear.service.ConduitService

/** Status screen: link state, registered apps and per-app traffic on the watch. */
@Composable
fun WatchWearStatusScreen(
    onOpenFaces: () -> Unit = {},
    onRequestBluetoothPermission: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val snapshot by ConduitRuntime.state.collectAsState()
    val btLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted || WearLinkPermissions.isGranted(context)) {
            ConduitService.start(context)
        }
    }
    val effectiveSnapshot = if (
        !WearLinkPermissions.isGranted(context) &&
        snapshot.linkState == ConduitProtocol.STATUS_STOPPED
    ) {
        snapshot.copy(linkState = ConduitProtocol.STATUS_PERMISSION_MISSING)
    } else {
        snapshot
    }
    WatchWearStatusContent(
        snapshot = effectiveSnapshot,
        onOpenFaces = onOpenFaces,
        onRequestBluetoothPermission = onRequestBluetoothPermission
            ?: { btLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) },
    )
}
