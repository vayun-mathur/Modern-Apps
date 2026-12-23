package com.vayunmathur.auto.platform

import com.vayunmathur.auto.Route
import com.vayunmathur.library.util.NavBackStack

/** The car destination a selected app id names; null is the Coolwalk dashboard. */
fun carRouteFor(selectedAppId: String?): Route = selectedAppId?.let { Route.App(it) } ?: Route.LauncherHome

/**
 * Navigates the car-side stack to [target].
 *
 * The stack is rooted at [Route.LauncherHome] with at most one secondary car
 * destination ([Route.AppLauncher], [Route.Notifications], [Route.InCall], or
 * [Route.App]) stacked above it, so switching between car surfaces swaps in
 * place without growing an unbounded back stack.
 */
fun navigateCarRoute(
    backStack: NavBackStack<Route>,
    target: Route,
) {
    val top = backStack.backStack.lastOrNull()
    if (top == target) return
    when {
        target is Route.LauncherHome -> backStack.reset(Route.LauncherHome)
        top is Route.LauncherHome -> backStack.add(target)
        top is Route.App || top is Route.AppLauncher || top is Route.Notifications || top is Route.InCall ->
            backStack.setLast(target)
        else -> backStack.reset(Route.LauncherHome, target)
    }
}

/**
 * Projects a selected hosted-app id onto the car-side stack, kept free of
 * composition so unit tests can drive it with a plain [NavBackStack].
 *
 * Selecting an app pushes or replaces the top car destination with [Route.App].
 * Clearing the selection pops a hosted [Route.App] (or [Route.Loading]) back
 * to [Route.LauncherHome] while preserving non-app launcher destinations
 * ([Route.AppLauncher], [Route.Notifications], [Route.InCall]) that already
 * have a null app selection.
 */
fun syncCarRoute(
    backStack: NavBackStack<Route>,
    selectedAppId: String?,
) {
    if (selectedAppId != null) {
        navigateCarRoute(backStack, Route.App(selectedAppId))
        return
    }
    val top = backStack.backStack.lastOrNull()
    if (top is Route.App || top is Route.Loading || top == null) {
        backStack.reset(Route.LauncherHome)
    }
}
