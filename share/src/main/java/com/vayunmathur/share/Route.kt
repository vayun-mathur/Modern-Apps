package com.vayunmathur.share

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Navigation destinations for Share. */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading hold while initial nearby-device discovery settles. */
    @Serializable
    data object Loading : Route

    /** Main send screen: outgoing files and nearby devices. */
    @Serializable
    data object Share : Route
}
