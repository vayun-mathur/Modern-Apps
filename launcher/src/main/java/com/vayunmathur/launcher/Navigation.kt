package com.vayunmathur.launcher

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.vayunmathur.launcher.platform.ActivityBridge
import com.vayunmathur.launcher.platform.LauncherViewModel
import com.vayunmathur.launcher.platform.LocalActivityBridge
import com.vayunmathur.launcher.platform.LocalIconLoader
import com.vayunmathur.launcher.ui.HomePage
import com.vayunmathur.launcher.ui.LauncherLoadingScreen
import com.vayunmathur.launcher.ui.SettingsPage
import com.vayunmathur.launcher.ui.components.LauncherDragController
import com.vayunmathur.launcher.ui.components.LocalLauncherDrag
import com.vayunmathur.launcher.ui.dialogs.UninstallDialogContent
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.OpenSettingsIfRequested
import com.vayunmathur.library.util.rememberLoadingNavBackStack

@Composable
fun Navigation(
    viewModel: LauncherViewModel,
    bridge: ActivityBridge,
    onBackStackReady: (NavBackStack<Route>) -> Unit = {},
) {
    val hasLoaded by viewModel.hasLoaded.collectAsState()
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.Home },
        )
    SideEffect { onBackStackReady(backStack) }
    backStack.OpenSettingsIfRequested(Route.Settings)

    // One controller for the whole app, above the nav host, so it outlives anything opening over
    // the home screen while a drag is in flight.
    val dragController = remember { LauncherDragController() }

    CompositionLocalProvider(
        LocalActivityBridge provides bridge,
        LocalIconLoader provides viewModel,
        LocalLauncherDrag provides dragController,
    ) {
        // Transparent, so the wallpaper that Theme.Launcher's window exposes is actually visible.
        // The Scaffold inside MainNavigation otherwise paints an opaque colorScheme.background
        // straight over it.
        MainNavigation(backStack, containerColor = Color.Transparent) {
            entry<Route.Loading>(metadata = LoadingPage()) { LauncherLoadingScreen() }
            entry<Route.Home> { HomePage(backStack, viewModel) }
            entry<Route.Settings> { SettingsPage(backStack, viewModel) }
            entry<Route.UninstallDialog>(metadata = DialogPage()) { route ->
                val popDialog = {
                    if (backStack.backStack.lastOrNull() is Route.UninstallDialog) {
                        backStack.pop()
                    }
                }
                UninstallDialogContent(
                    label = route.label,
                    onConfirm = {
                        popDialog()
                        viewModel.uninstallItem(route.itemId)
                    },
                    onDismiss = popDialog,
                )
            }
        }
    }
}
