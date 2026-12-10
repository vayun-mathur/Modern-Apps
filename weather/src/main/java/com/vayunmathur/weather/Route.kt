package com.vayunmathur.weather

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

// SCREENSHOT COVERAGE EXCEPTION: WeatherMap: the map page draws through the native vector-map surface (library:map VectorMap), which Layoutlib cannot render, so no static capture can show it
/** Contract for route. */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading destination shown until saved locations and cached forecast hydrate from Room. */
    @Serializable
    data object Loading : Route

    /**
     * Home forecast for [locationId]. Null (the start destination and any
     * restored entry without a selection) means the first saved location;
     * [com.vayunmathur.weather.ui.HomePage] resolves null — and any id whose
     * row was deleted — to that first location, so the selection lives
     * exactly here in the back stack, never in remembered UI state.
     */
    @Serializable
    data class Home(val locationId: Long? = null) : Route

    /** Singleton holding search location state and operations. */
    @Serializable
    data object SearchLocation : Route

    /** App settings (library settings page; see ui/SettingsPage.kt). */
    @Serializable
    data object Settings : Route

    /** Immutable value describing weather map. */
    @Serializable
    data class WeatherMap(
        val latitude: Double,
        val longitude: Double,
        val name: String,
        val isoTime: String? = null,
        val metric: String,
    ) : Route
}
