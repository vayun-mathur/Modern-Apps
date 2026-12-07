package com.vayunmathur.home.domain

import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.LevelAttribute
import com.vayunmathur.home.protocol.LevelCommand
import com.vayunmathur.home.protocol.OnOffAttribute
import com.vayunmathur.home.protocol.OnOffCommand

/** A command outcome: the new state plus whether anything actually changed. */
data class ReduceResult(
    val state: HubState,
    val applied: Boolean,
    val detail: String = "",
)

/**
 * Pure hub state transitions.
 *
 * Both the hub (applying a phone's command to its registry) and the phone
 * (folding hub state updates into its snapshot) run the same rules, so the
 * two ends cannot drift on what a command means. Actuation (driving the TV
 * volume, or a future Matter node) happens outside this reducer; the hub
 * applies the command here only after its controller accepted it.
 */
object HubReducer {
    /** Folds one reported attribute value into [state]. */
    fun applyAttribute(
        state: HubState,
        attribute: HubAttributeState,
    ): HubState {
        val next =
            state.attributes.filterNot {
                it.nodeId == attribute.nodeId &&
                    it.endpointId == attribute.endpointId &&
                    it.clusterId == attribute.clusterId &&
                    it.attributeId == attribute.attributeId
            } + attribute
        return state.copy(attributes = next)
    }

    /**
     * Applies an OnOff or LevelControl command to [state].
     *
     * Unknown devices, endpoints, clusters and commands are refused
     * ([ReduceResult.applied] false) rather than silently dropped, so the
     * hub can answer the phone with the reason.
     */
    fun applyCommand(
        state: HubState,
        nodeId: Long,
        endpointId: Int,
        clusterId: Int,
        commandId: Int,
        args: Map<String, String>,
    ): ReduceResult {
        val device =
            state.device(nodeId)
                ?: return ReduceResult(state, applied = false, detail = "No such device.")
        if (endpointId !in device.endpoints) {
            return ReduceResult(state, applied = false, detail = "No such endpoint.")
        }
        if (clusterId !in (device.endpoints[endpointId] ?: emptyList())) {
            return ReduceResult(state, applied = false, detail = "Device has no such cluster.")
        }
        return when (clusterId) {
            ClusterId.ON_OFF -> applyOnOff(state, nodeId, endpointId, commandId)
            ClusterId.LEVEL_CONTROL -> applyLevel(state, nodeId, endpointId, commandId, args)
            else -> ReduceResult(state, applied = false, detail = "Cluster is read-only here.")
        }
    }

    private fun applyOnOff(
        state: HubState,
        nodeId: Long,
        endpointId: Int,
        commandId: Int,
    ): ReduceResult {
        val current =
            state
                .attribute(nodeId, endpointId, ClusterId.ON_OFF, OnOffAttribute.ON_OFF)
                ?.let { parseOnOff(it) } ?: false
        val next =
            when (commandId) {
                OnOffCommand.ON -> true
                OnOffCommand.OFF -> false
                OnOffCommand.TOGGLE -> !current
                else -> return ReduceResult(state, applied = false, detail = "No such command.")
            }
        val attribute = HubAttributeState(nodeId, endpointId, ClusterId.ON_OFF, OnOffAttribute.ON_OFF, next.toString())
        return ReduceResult(applyAttribute(state, attribute), applied = true)
    }

    private fun applyLevel(
        state: HubState,
        nodeId: Long,
        endpointId: Int,
        commandId: Int,
        args: Map<String, String>,
    ): ReduceResult {
        if (commandId != LevelCommand.MOVE_TO_LEVEL) {
            return ReduceResult(state, applied = false, detail = "No such command.")
        }
        val level =
            args[LevelCommand.ARG_LEVEL]?.let { parseLevel(it) }
                ?: return ReduceResult(state, applied = false, detail = "A level is required.")
        val attribute =
            HubAttributeState(
                nodeId,
                endpointId,
                ClusterId.LEVEL_CONTROL,
                LevelAttribute.CURRENT_LEVEL,
                level.toString(),
            )
        return ReduceResult(applyAttribute(state, attribute), applied = true)
    }
}

/**
 * The control path to physical devices.
 *
 * Today the only implementation drives the hub TV's own audio endpoint and
 * hub-kept state. A real Matter controller (CHIP/connectedhomeip) slots in
 * behind this interface once its native SDK is available to the repo; see
 * `home/AGENTS.md` for exactly what that integration still needs.
 */
interface MatterController {
    /**
     * Applies one command to a device. Returns true when the device
     * accepted it. Implementations must not throw for an unreachable or
     * unknown device; they return false and the hub reports the failure.
     */
    suspend fun applyCommand(
        device: HubDeviceState,
        endpointId: Int,
        clusterId: Int,
        commandId: Int,
        args: Map<String, String>,
    ): Boolean
}
