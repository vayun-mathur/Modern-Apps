package com.vayunmathur.home.platform

import android.content.Context
import com.vayunmathur.home.domain.HubDeviceState
import com.vayunmathur.home.domain.MatterCommissioning
import com.vayunmathur.home.domain.MatterController
import com.vayunmathur.home.domain.isValidManualCode
import com.vayunmathur.home.domain.normalizeManualCode

/** Outcome of a commissioning attempt: applied plus the reason when not. */
data class CommissionOutcome(
    val applied: Boolean,
    val detail: String = "",
)

/**
 * The [MatterController] for real external Matter nodes.
 *
 * Commands and commissioning run through [MatterTransport] — the vendored
 * CHIP controller ([ChipMatterTransport]) when [ChipControllerNative]
 * loaded, nothing when it did not. Unavailability is honest: without a
 * transport every attempt returns not-applied with
 * [MatterCommissioning.TRANSPORT_UNAVAILABLE], and the hub records no
 * state a device never took. Discovery and the registry record are
 * unaffected — they live in the hub/domain layers.
 *
 * [transportAvailable] and [transportProvider] are injectable so unit
 * tests can pin both the unavailable path and the transport-backed path
 * without loading a native library.
 */
class MatterNodeController(
    private val transportAvailable: () -> Boolean = { ChipControllerNative.available },
    private val transportProvider: () -> MatterTransport? = { null },
) : MatterController {
    /** True only when a real CHIP transport can carry commands. */
    fun isAvailable(): Boolean = transportAvailable()

    override suspend fun applyCommand(
        device: HubDeviceState,
        endpointId: Int,
        clusterId: Int,
        commandId: Int,
        args: Map<String, String>,
    ): Boolean {
        val transport = transport() ?: return false
        return runCatching { transport.invoke(device, endpointId, clusterId, commandId, args) }
            .getOrDefault(false)
    }

    /**
     * Attempts commissioning of [device] with the manual [setupCode] the
     * user entered. The device keeps its registry node id as its fabric
     * node id. Without a code, or with a malformed one, no attempt starts.
     */
    suspend fun commission(
        device: HubDeviceState,
        setupCode: String = "",
    ): CommissionOutcome {
        val transport =
            transport()
                ?: return CommissionOutcome(applied = false, detail = MatterCommissioning.TRANSPORT_UNAVAILABLE)
        val normalized = normalizeManualCode(setupCode)
        if (normalized.isEmpty()) {
            return CommissionOutcome(applied = false, detail = MatterCommissioning.SETUP_CODE_REQUIRED)
        }
        if (!isValidManualCode(normalized)) {
            return CommissionOutcome(
                applied = false,
                detail = "That is not a valid manual pairing code (11 or 21 digits).",
            )
        }
        return runCatching { transport.commission(device.nodeId, normalized) }
            .getOrElse { failure ->
                CommissionOutcome(
                    applied = false,
                    detail = "Commissioning failed: ${failure.message ?: "controller error"}",
                )
            }
    }

    private fun transport(): MatterTransport? = if (transportAvailable()) transportProvider() else null

    /** Factories for production wiring. */
    companion object {
        /** Production wiring: the CHIP transport over the hub's own fabric. */
        fun create(context: Context): MatterNodeController {
            val transport by lazy { ChipMatterTransport(context) }
            return MatterNodeController(
                transportAvailable = { ChipControllerNative.available },
                transportProvider = { transport },
            )
        }
    }
}
