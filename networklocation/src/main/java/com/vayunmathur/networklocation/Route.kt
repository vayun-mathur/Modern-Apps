package com.vayunmathur.networklocation

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Navigation routes for offline-database setup and location status. */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading destination shown while offline-database availability loads. */
    @Serializable
    data object Loading : Route

    /** Offline-database download. Shown until every database is on disk. */
    @Serializable
    data object Setup : Route

    /** Live GPS, network-location and geocoder check, once the databases are installed. */
    @Serializable
    data object Status : Route
}
