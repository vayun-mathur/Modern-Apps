package com.vayunmathur.updater

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/**
 * Navigation destinations for the updater: startup loading hold and the main updater screen.
 */
@Serializable
sealed interface Route : NavKey {

    /** Startup loading hold while initial running-build and preference state loads. */
    @Serializable
    data object Loading : Route

    /** Current build, update state, and the controls. */
    @Serializable
    data object Home : Route
}
