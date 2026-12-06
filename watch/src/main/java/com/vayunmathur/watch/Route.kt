package com.vayunmathur.watch

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Navigation destinations for the Watch (phone) app. */
@Serializable
sealed interface Route : NavKey {
    /** Conduit link status, registered apps and per-app traffic. */
    @Serializable
    data object Status : Route

    /** Media controls: notification-listener grant plus bridged sessions. */
    @Serializable
    data object Media : Route
}
