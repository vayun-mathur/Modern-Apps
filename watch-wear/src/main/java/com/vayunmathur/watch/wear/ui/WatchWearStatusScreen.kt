package com.vayunmathur.watch.wear.ui

import android.Manifest
import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkPermissions
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitRuntime
import com.vayunmathur.watch.wear.service.ConduitService

private const val TAG = "WatchWearStatusScreen"

/** Status screen: link state, registered apps and per-app traffic on the watch. */
@Composable
fun WatchWearStatusScreen(
    onOpenFaces: () -> Unit = {},
    onRequestBluetoothPermission: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snapshot by ConduitRuntime.state.collectAsState()
    var permissionRefreshTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    permissionRefreshTick++
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val btLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            permissionRefreshTick++
            if (granted || WearLinkPermissions.isGranted(context)) {
                ConduitService.start(context)
            }
        }
    val btGranted = remember(permissionRefreshTick, context) { WearLinkPermissions.isGranted(context) }
    val effectiveSnapshot =
        if (!btGranted && snapshot.linkState == ConduitProtocol.STATUS_STOPPED) {
            snapshot.copy(linkState = ConduitProtocol.STATUS_PERMISSION_MISSING)
        } else {
            snapshot
        }
    WatchWearStatusContent(
        snapshot = effectiveSnapshot,
        onOpenFaces = onOpenFaces,
        onRequestBluetoothPermission =
            onRequestBluetoothPermission ?: {
                try {
                    btLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                } catch (e: ActivityNotFoundException) {
                    Log.status(TAG, "Bluetooth permission prompt unavailable", e)
                } catch (e: SecurityException) {
                    Log.status(TAG, "Bluetooth permission prompt denied", e)
                }
            },
    )
}
