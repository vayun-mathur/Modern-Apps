package com.vayunmathur.home.platform

import com.vayunmathur.home.domain.HubDeviceState
import com.vayunmathur.home.domain.MatterCommissioning
import com.vayunmathur.home.domain.MatterController

/** Outcome of a commissioning attempt: applied plus the reason when not. */
data class CommissionOutcome(
    val applied: Boolean,
    val detail: String = "",
)

/**
 * The [MatterController] for real external Matter nodes.
 *
 * Until a CHIP controller transport is vendored behind
 * [ChipControllerNative], this controller is honestly unavailable: every
 * command and every commissioning attempt returns not-applied with
 * [MatterCommissioning.TRANSPORT_UNAVAILABLE] as the reason, and the hub
 * surfaces that reason to the phone/TV instead of recording a state
 * change the device never took. Discovery and the registry record are
 * unaffected — they are real today and live in the hub/domain layers.
 *
 * [transportAvailable] is injectable so unit tests can pin the
 * unavailable path without loading a native library.
 */
class MatterNodeController(
    private val transportAvailable: () -> Boolean = { ChipControllerNative.available },
) : MatterController {
    /** True only when a real CHIP transport can carry commands. */
    fun isAvailable(): Boolean = transportAvailable()

    override suspend fun applyCommand(
        device: HubDeviceState,
        endpointId: Int,
        clusterId: Int,
        commandId: Int,
        args: Map<String, String>,
    ): Boolean = transportAvailable()

    /** Attempts commissioning; unavailable until the CHIP transport exists. */
    suspend fun commission(device: HubDeviceState): CommissionOutcome =
        if (transportAvailable()) {
            // No commissioning implementation exists behind the seam yet:
            // availability without an implementation must still not fake
            // success, so this stays not-applied until CHIP lands.
            CommissionOutcome(applied = false, detail = "Matter commissioning is not implemented yet.")
        } else {
            CommissionOutcome(applied = false, detail = MatterCommissioning.TRANSPORT_UNAVAILABLE)
        }
}
