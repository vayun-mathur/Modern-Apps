package com.vayunmathur.contacts.ui

import com.vayunmathur.contacts.Route
import com.vayunmathur.library.util.NavBackStack

/**
 * The tab a deep link starts on: App Info and Settings links start on
 * Settings, a groups link on Groups, anything else on the Contacts home tab.
 */
internal fun startTabFor(initialRoute: Route?, launchedFromAppInfo: Boolean): Route = when {
    launchedFromAppInfo || initialRoute is Route.Settings -> Route.Settings
    initialRoute is Route.GroupsList -> Route.GroupsList()
    initialRoute is Route.ContactsList -> Route.ContactsList
    else -> Route.ContactsList
}

/**
 * The root route for [initialRoute]: tab routes start on their sibling tab,
 * while non-tab deep links (detail/edit/import) keep their previous shape —
 * the route itself is the root, with the bottom bar showing no tab selected.
 */
internal fun resolveStartRoute(initialRoute: Route?, launchedFromAppInfo: Boolean): Route =
    when (initialRoute) {
        is Route.ContactsList, is Route.GroupsList, is Route.Settings, is Route.Loading, null ->
            startTabFor(initialRoute, launchedFromAppInfo)
        else -> initialRoute
    }

/**
 * Applies a warm deep link: tab routes reset to that sibling (the groups expand
 * arg travels via groupsExpandId); non-tab routes push if not already on top.
 */
internal fun applyWarmDeepLink(
    backStack: NavBackStack<Route>,
    pending: Route,
) {
    when (pending) {
        is Route.ContactsList -> backStack.reset(Route.ContactsList)
        is Route.GroupsList -> backStack.reset(Route.GroupsList())
        is Route.Settings -> backStack.reset(Route.Settings)
        is Route.Loading -> Unit
        else -> if (pending.shouldPushOnto(backStack)) backStack.add(pending)
    }
}
