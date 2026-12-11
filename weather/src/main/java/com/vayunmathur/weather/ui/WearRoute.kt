package com.vayunmathur.weather.ui

/** Destinations inside the watch experience hosted by [WearMainActivity]. */
sealed interface WearRoute {
    /** Saved locations overview screen on the watch. */
    data object Locations : WearRoute

    /** Forecast detail screen for one synced [locationId]. */
    data class Location(
        val locationId: Long,
    ) : WearRoute
}
