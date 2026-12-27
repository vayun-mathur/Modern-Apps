package com.vayunmathur.games.kart.domain

import com.vayunmathur.sdk.controller.AXIS_BRAKE
import com.vayunmathur.sdk.controller.AXIS_COUNT
import com.vayunmathur.sdk.controller.AXIS_LEFT_X
import com.vayunmathur.sdk.controller.AXIS_THROTTLE
import com.vayunmathur.sdk.controller.ControllerButton
import com.vayunmathur.sdk.controller.ControllerInput

/**
 * Which on-screen touch controls are held right now.
 */
data class TouchDriveState(
    val steerLeft: Boolean = false,
    val steerRight: Boolean = false,
    val gas: Boolean = false,
    val brake: Boolean = false,
    val drift: Boolean = false,
    val item: Boolean = false,
    val itemBack: Boolean = false,
    val lookBack: Boolean = false,
) {
    /** Shared constants and helpers for TouchDriveState. */
    companion object {
        /** Nothing held: the kart coasts. */
        val RELEASED = TouchDriveState()
    }

    /** The kart control these held buttons mean, before the stick curve. */
    fun toKartControl(): KartControl =
        KartControl(
            throttle = if (gas) 1f else 0f,
            steering = (if (steerRight) 1f else 0f) + (if (steerLeft) -1f else 0f),
            brake = if (brake) 1f else 0f,
            drift = drift,
            itemUse = item,
            itemBack = itemBack,
            lookBack = lookBack,
            trick = drift,
        )

    /** Encode onto the shared [ControllerInput] shape every input source uses. */
    fun toControllerInput(
        playerId: String,
        seq: Long = 0L,
    ): ControllerInput {
        val control = toKartControl()
        val axes = MutableList(AXIS_COUNT) { 0f }
        axes[AXIS_LEFT_X] = control.steering
        axes[AXIS_THROTTLE] = control.throttle
        axes[AXIS_BRAKE] = control.brake
        var buttons = 0L
        if (drift) buttons = buttons or ControllerButton.RIGHT_SHOULDER.bit
        if (item) buttons = buttons or ControllerButton.A.bit
        if (itemBack) buttons = buttons or ControllerButton.Y.bit
        if (lookBack) buttons = buttons or ControllerButton.X.bit
        return ControllerInput(playerId = playerId, seq = seq, buttons = buttons, axes = axes)
    }
}
