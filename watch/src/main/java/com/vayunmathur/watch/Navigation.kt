package com.vayunmathur.watch

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.watch.service.ConduitService
import com.vayunmathur.watch.ui.FacesScreen
import com.vayunmathur.watch.ui.MediaControlsScreen
import com.vayunmathur.watch.ui.WatchStatusScreen

@Composable
fun Navigation() {
    val backStack = rememberNavBackStack<Route>(Route.Status)
    val context = LocalContext.current
    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            if (granted) ConduitService.start(context)
        }
    MainNavigation(backStack) {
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
