package com.vayunmathur.auto.platform

import com.vayunmathur.auto.Route
import com.vayunmathur.library.util.NavBackStack

/**
 * The car destination a selected app id names; null is the Coolwalk dashboard.
 *
 * Resolves [CarAppKind.BUILT_IN_PHONE] (or `"builtin:phone"`) to [Route.Phone],
 * [CarAppKind.MEDIA_BROWSER] to [Route.MediaApp], and `CarAppService` apps to
 * [Route.App].
 */
fun carRouteFor(
    selectedAppId: String?,
    discovered: List<DiscoveredApp> = emptyList(),
): Route {
    if (selectedAppId == null) return Route.LauncherHome
    if (selectedAppId == CarAppDiscovery.BUILT_IN_PHONE_ID) return Route.Phone
    return when (discovered.firstOrNull { it.id == selectedAppId }?.kind) {
        CarAppKind.BUILT_IN_PHONE -> Route.Phone
        CarAppKind.MEDIA_BROWSER -> Route.MediaApp(selectedAppId)
        CarAppKind.CAR_APP_SERVICE, null -> Route.App(selectedAppId)
    }
}

/**
 * Navigates the car-side stack to [target].
 *
 * The stack is rooted at [Route.LauncherHome] with at most one secondary car
 * destination ([Route.AppLauncher], [Route.Notifications], [Route.Phone],
 * [Route.InCall], [Route.MediaApp], or [Route.App]) stacked above it, so
 * switching between car surfaces swaps in place without growing an unbounded
 * back stack.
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
        isSecondaryCarRoute(top) -> backStack.setLast(target)
        else -> backStack.reset(Route.LauncherHome, target)
    }
}

/**
 * Projects a selected app id onto the car-side stack, kept free of composition
 * so unit tests can drive it with a plain [NavBackStack].
 *
 * Selecting an app pushes or replaces the top car destination with [Route.App],
 * [Route.MediaApp], or [Route.Phone]. Clearing the selection pops an app/phone
 * route (or [Route.Loading]) back to [Route.LauncherHome] while preserving
 * non-app launcher destinations ([Route.AppLauncher], [Route.Notifications],
 * [Route.InCall]) that already have a null app selection.
 */
fun syncCarRoute(
    backStack: NavBackStack<Route>,
    selectedAppId: String?,
    discovered: List<DiscoveredApp> = emptyList(),
) {
    if (selectedAppId != null) {
        navigateCarRoute(backStack, carRouteFor(selectedAppId, discovered))
        return
    }
    val top = backStack.backStack.lastOrNull()
    if (isSelectionOwnedRoute(top)) {
        backStack.reset(Route.LauncherHome)
    }
}

private fun isSelectionOwnedRoute(route: Route?): Boolean =
    when (route) {
        is Route.App, is Route.MediaApp, is Route.Phone, is Route.Loading, null -> true
        else -> false
    }

private fun isSecondaryCarRoute(route: Route?): Boolean =
    route is Route.App ||
        route is Route.MediaApp ||
        route is Route.Phone ||
        route is Route.AppLauncher ||
        route is Route.Notifications ||
        route is Route.InCall
