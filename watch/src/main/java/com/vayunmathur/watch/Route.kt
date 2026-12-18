package com.vayunmathur.watch

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Navigation destinations for the Watch (phone) app. */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading destination shown until the conduit service publishes its initial snapshot. */
    @Serializable
    data object Loading : Route

    /** Conduit link status, registered apps and per-app traffic. */
    @Serializable
    data object Status : Route

    /** Media controls: notification-listener grant plus bridged sessions. */
    @Serializable
    data object Media : Route

    /** Watch faces: catalogue from the watch; tapping a face opens its system picker on the watch. */
    @Serializable
    data object Faces : Route

    /** Bootstrap: install the watch conduit + app store onto a bare watch over ADB. */
    @Serializable
    data object Bootstrap : Route
}
