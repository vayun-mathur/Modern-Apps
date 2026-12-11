package com.vayunmathur.emergency

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.emergency.platform.EmergencyViewModel
import com.vayunmathur.emergency.ui.EditInfoPage
import com.vayunmathur.emergency.ui.EmergencyLoadingScreen
import com.vayunmathur.emergency.ui.ViewInfoScreen
import com.vayunmathur.library.util.DetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack

/**
 * Navigation host for the info surfaces: loading, view, and edit.
 *
 * The SOS countdown is not hosted here: it keeps its own activity (see SosActivity in the
 * manifest) and renders through [com.vayunmathur.emergency.ui.SosNavigation]. When
 * [deviceLocked] is true, navigation strictly restricts the host to read-only [Route.ViewInfo].
 */
@Composable
fun Navigation(
    viewModel: EmergencyViewModel,
    initialRoute: Route = Route.ViewInfo,
    externalRoute: Route? = null,
    onExternalRouteConsumed: () -> Unit = {},
    deviceLocked: Boolean = false,
) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val extra =
        if (deviceLocked || initialRoute == Route.ViewInfo || initialRoute == Route.Loading) {
            emptyList()
        } else {
            listOf(initialRoute)
        }
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.ViewInfo },
            extra = extra,
        )

    LaunchedEffect(deviceLocked) {
        if (deviceLocked) {
            val root = if (hasLoaded) Route.ViewInfo else Route.Loading
            backStack.reset(root)
        }
    }

    LaunchedEffect(externalRoute, deviceLocked) {
        val route = externalRoute ?: return@LaunchedEffect
        val root = if (hasLoaded) Route.ViewInfo else Route.Loading
        when (route) {
            Route.Loading -> Unit
            Route.ViewInfo -> backStack.reset(root)
            Route.EditInfo -> {
                if (deviceLocked) {
                    backStack.reset(root)
                } else {
                    backStack.reset(root, Route.EditInfo)
                }
            }
            Route.Sos -> Unit // never routed into this host; SosActivity owns it
        }
        onExternalRouteConsumed()
    }

    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            EmergencyLoadingScreen()
        }
        entry<Route.ViewInfo>(metadata = ListPage()) {
            val state by viewModel.state.collectAsStateWithLifecycle()
            ViewInfoScreen(state = state)
        }
        entry<Route.EditInfo>(metadata = DetailPage()) {
            if (deviceLocked) {
                val state by viewModel.state.collectAsStateWithLifecycle()
                ViewInfoScreen(state = state)
            } else {
                EditInfoPage(viewModel = viewModel)
            }
        }
    }
}
