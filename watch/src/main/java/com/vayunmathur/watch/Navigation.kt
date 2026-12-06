package com.vayunmathur.watch

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.watch.ui.FacesScreen
import com.vayunmathur.watch.ui.MediaControlsScreen
import com.vayunmathur.watch.ui.WatchStatusScreen

@Composable
fun Navigation() {
    val backStack = rememberNavBackStack<Route>(Route.Status)
    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { }
    MainNavigation(backStack) {
        entry<Route.Media> {
            MediaControlsScreen()
        }
        entry<Route.Faces> {
            FacesScreen()
        }
        entry<Route.Status> {
            WatchStatusScreen(
                onGrantPermission = {
                    permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                },
                onOpenMedia = { backStack.add(Route.Media) },
                onOpenFaces = { backStack.add(Route.Faces) },
            )
        }
    }
}
