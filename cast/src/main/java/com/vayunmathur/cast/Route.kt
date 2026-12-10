package com.vayunmathur.cast

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Navigation destinations for the cast app. */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading hold while initial session state and mDNS receiver discovery settle. */
    @Serializable
    data object Loading : Route

    /** Main cast screen: device list, source picker and transport, in one place. */
    @Serializable
    data object Cast : Route
}
