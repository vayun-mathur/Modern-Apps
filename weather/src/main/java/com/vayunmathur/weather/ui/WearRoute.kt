package com.vayunmathur.weather.ui

/** Destinations inside the watch experience hosted by [WearMainActivity]. */
sealed interface WearRoute {
    /** Weather home screen for one synced location (`null` resolves to primary/first). */
    data class Location(
        val locationId: Long? = null,
    ) : WearRoute

    /** Tabbed hourly / daily forecast detail screen (`initialTab`: 0 = hourly, 1 = daily). */
    data class Forecast(
        val locationId: Long,
        val initialTab: Int = 0,
    ) : WearRoute

    /** Saved locations switcher screen on the watch. */
    data object Locations : WearRoute
}
