package com.vayunmathur.home

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/**
 * Home client destinations for phone and TV form factors.
 *
 * Major screen changes are routes carrying their ids, never in-screen state
 * machines. Both form factors talk to the dedicated Wi-Fi Matter hub over
 * `_ma-home._tcp`.
 */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading hold while initial persisted hub preferences load. */
    @Serializable
    data object Loading : Route

    /** Phone: hardware Matter hubs found on the LAN (plus last hub and BLE setup). */
    @Serializable
    data object Hubs : Route

    /** Phone: first-boot BLE Wi-Fi provisioning for an unconfigured hardware hub. */
    @Serializable
    data object HubSetup : Route

    /** Phone: one connected hub's rooms, devices, and health. */
    @Serializable
    data class Hub(
        val hubId: String,
    ) : Route

    /** Phone: one device's controls and settings on the connected hub. */
    @Serializable
    data class Device(
        val nodeId: Long,
    ) : Route

    /**
     * Phone: commission a Matter device onto the connected hub's fabric.
     * When [nodeId] is null, commissions a brand-new device from a QR or manual
     * pairing payload (BLE/Thread or Wi-Fi).
     */
    @Serializable
    data class Commission(
        val nodeId: Long? = null,
    ) : Route

    /** Phone: arrive/leave-home automations (phone-local, Wi-Fi triggered). */
    @Serializable
    data object Automations : Route

    /** Phone: create or edit one automation rule. A null [ruleId] creates a new rule. */
    @Serializable
    data class AutomationEditor(
        val ruleId: String? = null,
    ) : Route

    /** TV: D-pad hub picker for hardware Matter hubs on the LAN. */
    @Serializable
    data object TvHubs : Route

    /** TV: D-pad rooms and devices grid on one connected Matter hub. */
    @Serializable
    data class TvHub(
        val hubId: String,
    ) : Route

    /** TV: D-pad controls for one device on the connected hub. */
    @Serializable
    data class TvDevice(
        val nodeId: Long,
    ) : Route
}
