package com.vayunmathur.home.platform

import com.vayunmathur.home.domain.HubDeviceState

/**
 * The seam between the hub's Matter registry and a real CHIP controller.
 *
 * [MatterNodeController] talks only to this interface, so unit tests fake
 * the transport and never load a native library; the production
 * implementation is [ChipMatterTransport], which owns the vendored
 * connectedhomeip controller behind [ChipControllerNative]. Every method
 * reports failure as a value — a transport never throws into hub code.
 */
interface MatterTransport {
    /**
     * Commissions [nodeId] with the user-supplied manual [setupCode]
     * (11- or 21-digit Matter manual pairing code). The outcome is driven
     * by the controller's real commissioning callbacks, never assumed.
     */
    suspend fun commission(
        nodeId: Long,
        setupCode: String,
    ): CommissionOutcome

    /**
     * Invokes one command on an operational node. True only when the
     * device answered the invoke successfully.
     */
    suspend fun invoke(
        device: HubDeviceState,
        endpointId: Int,
        clusterId: Int,
        commandId: Int,
        args: Map<String, String>,
    ): Boolean
}
