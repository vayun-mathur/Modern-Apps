package com.vayunmathur.watch

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.watch.service.ConduitService
import com.vayunmathur.watch.ui.FacesScreen
import com.vayunmathur.watch.ui.MediaControlsScreen
import com.vayunmathur.watch.ui.WatchLoadingScreen
import com.vayunmathur.watch.ui.WatchStatusScreen

@Composable
fun Navigation() {
    val hasLoaded by ConduitService.hasLoaded.collectAsState()
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.Status },
        )
    val context = LocalContext.current
    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            if (granted) ConduitService.start(context)
        }
    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            WatchLoadingScreen()
        }
        entry<Route.Media> {
            MediaControlsScreen(onNavigateBack = { backStack.pop() })
        }
        entry<Route.Faces> {
            FacesScreen(onNavigateBack = { backStack.pop() })
        }
        entry<Route.Status> {
            WatchStatusScreen(
                onGrantPermission = {
                    permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                },
                onOpenMedia = { backStack.pushOrReplace(Route.Media) },
                onOpenFaces = { backStack.pushOrReplace(Route.Faces) },
            )
        }
    }
}
