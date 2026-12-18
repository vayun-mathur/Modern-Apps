package com.vayunmathur.watch

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.watch.data.WatchPrefs
import com.vayunmathur.watch.service.ConduitService
import com.vayunmathur.watch.service.MediaSessionBridge
import com.vayunmathur.watch.service.WatchFacesBridge
import com.vayunmathur.watch.ui.BootstrapScreen
import com.vayunmathur.watch.ui.FacesScreen
import com.vayunmathur.watch.ui.MediaControlsScreen
import com.vayunmathur.watch.ui.WatchLoadingScreen
import com.vayunmathur.watch.ui.WatchStatusScreen

@Composable
fun Navigation() {
    val context = LocalContext.current
    val setupComplete by produceState<Boolean?>(initialValue = null, context) {
        WatchPrefs.isSetupComplete(context).collect { value = it }
    }
    LaunchedEffect(setupComplete) {
        if (setupComplete == true) {
            ConduitService.start(context)
            MediaSessionBridge.start(context)
            WatchFacesBridge.start(context)
        }
    }
    val hasLoaded by ConduitService.hasLoaded.collectAsState()
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = setupComplete == false || (setupComplete == true && hasLoaded),
            target = { if (setupComplete == true) Route.Status else Route.Bootstrap },
        )
    val messenger = rememberMessenger()
    val permissionDeniedText = stringResource(R.string.bluetooth_permission_denied)
    val permissionUnavailableText = stringResource(R.string.bluetooth_permission_unavailable)
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) ConduitService.start(context) else messenger.show(permissionDeniedText)
        }
    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) { WatchLoadingScreen() }
        entry<Route.Media> { MediaControlsScreen(onNavigateBack = { backStack.pop() }) }
        entry<Route.Faces> { FacesScreen(onNavigateBack = { backStack.pop() }) }
        entry<Route.Bootstrap> { BootstrapScreen(onSetupComplete = { backStack.reset(Route.Status) }) }
        entry<Route.Status> {
            WatchStatusScreen(
                onGrantPermission = {
                    runCatching { permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) }
                        .onFailure { err ->
                            Log.status("WatchNavigation", "bluetooth permission launch failed: ${err.message}")
                            messenger.show(permissionUnavailableText)
                        }
                },
                onOpenMedia = { backStack.pushOrReplace(Route.Media) },
                onOpenFaces = { backStack.pushOrReplace(Route.Faces) },
            )
        }
    }
}
