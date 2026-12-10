package com.vayunmathur.vpn

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Contract for route. */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading destination shown until Room emits the initial tunnel-config snapshot. */
    @Serializable
    data object Loading : Route

    /** The Tunnels tab: a sibling destination switched with `backStack.reset`. */
    @Serializable
    data object Tunnels : Route

    /**
     * Legacy Logging selector kept for deep links / restored stacks saved
     * before the leaderboards became routes. It never stays on the stack:
     * the Logging entry resolves [tab] to the sibling route below
     * (`siblingRouteForIndex`) and replaces itself with it.
     */
    @Serializable
    data class Logging(val tab: Int = 0) : Route

    /** The Top apps leaderboard sibling route (order 0 of the Logging group). */
    @Serializable
    data object LoggingTopApps : Route

    /** The Most visited leaderboard sibling route (order 1 of the Logging group). */
    @Serializable
    data object LoggingMostVisited : Route

    /** The Top domains by data leaderboard sibling route (order 2 of the Logging group). */
    @Serializable
    data object LoggingTopDomains : Route

    /** The Settings tab: a sibling destination switched with `backStack.reset`. */
    @Serializable
    data object Settings : Route

    /** Immutable value describing detail; carries id. */
    @Serializable
    data class Detail(val id: Long) : Route

    /** Singleton holding bypass list state and operations. */
    @Serializable
    data object BypassList : Route

    /**
     * The geo picker for `.mavpn`-imported servers: a pushed destination
     * listing countries. Drilling into a country/city and picking a server
     * are navigation too (see [GeoCountry]/[GeoCity]), matching how a tunnel
     * is picked today — the tunnel list pushes [Detail] with the config id.
     */
    @Serializable
    data object GeoPicker : Route

    /** One country in the geo picker; carries the ISO alpha-2 [countryCode]. */
    @Serializable
    data class GeoCountry(val countryCode: String) : Route

    /** One city in the geo picker; carries its [countryCode] and [city]. */
    @Serializable
    data class GeoCity(val countryCode: String, val city: String) : Route

    /** Confirmation for deleting all connection logs, pushed from the Logging tab. */
    @Serializable
    data object DeleteAllLogsDialog : Route
}
