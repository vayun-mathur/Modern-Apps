package com.vayunmathur.home

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/**
 * Home destinations for both roles of the single APK.
 *
 * Major screen changes are routes, never in-screen state machines: picking
 * a hub and opening a device are destinations carrying their ids. The TV
 * hub and the phone client share this graph; MainActivity seeds it with
 * the destination for the device's role.
 */
@Serializable
sealed interface Route : NavKey {
    /** Phone: hubs found on the LAN (and the remembered hub). */
    @Serializable
    data object Hubs : Route

    /** Phone: one connected hub's rooms and devices. */
    @Serializable
    data class Hub(
        val hubId: String,
    ) : Route

    /** Phone: one device's controls on the connected hub. */
    @Serializable
    data class Device(
        val nodeId: Long,
    ) : Route

    /** TV: hub status, rooms and devices. */
    @Serializable
    data object TvHome : Route

    /** TV: one device's controls, driven from the hub itself. */
    @Serializable
    data class TvDevice(
        val nodeId: Long,
    ) : Route

    /** TV: one discovered Matter node's commissioning detail and action. */
    @Serializable
    data class TvCommission(
        val nodeId: Long,
    ) : Route

    /** Phone: enter a discovered Matter node's manual pairing code. */
    @Serializable
    data class Commission(
        val nodeId: Long,
    ) : Route
}
