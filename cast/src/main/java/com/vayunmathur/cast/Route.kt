package com.vayunmathur.cast

import com.vayunmathur.cast.platform.ReceiverFailure
import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Navigation destinations for the Cast app (phone sender and TV receiver). */
@Serializable
sealed interface Route : NavKey {
    /** Phone startup loading hold while initial session state and mDNS discovery settle. */
    @Serializable
    data object Loading : Route

    /** Main phone cast screen: device list, source picker and transport, in one place. */
    @Serializable
    data object Cast : Route

    /** TV receiver loading the device identity and binding sockets. */
    @Serializable
    data object Starting : Route

    /** TV receiver announced on the LAN, waiting for a phone. */
    @Serializable
    data object Ready : Route

    /** TV receiver pairing: a phone we do not know is connecting; [code] is what the user types. */
    @Serializable
    data class Pairing(
        val senderName: String,
        val code: String,
        val attemptsLeft: Int,
        val codeChanged: Boolean = false,
    ) : Route

    /** TV receiver paired; the stream is being set up. */
    @Serializable
    data class Connected(val senderName: String) : Route

    /** TV receiver error state. */
    @Serializable
    data class Failed(val reason: ReceiverFailure) : Route
}
