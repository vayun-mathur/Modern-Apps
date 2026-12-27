package com.vayunmathur.games.kart.domain

import com.vayunmathur.sdk.controller.AXIS_BRAKE
import com.vayunmathur.sdk.controller.AXIS_COUNT
import com.vayunmathur.sdk.controller.AXIS_LEFT_X
import com.vayunmathur.sdk.controller.AXIS_THROTTLE
import com.vayunmathur.sdk.controller.ControllerButton
import com.vayunmathur.sdk.controller.ControllerInput

/**
 * Which on-screen touch controls are held right now.
 *
 * The phone's primary input: two steering thumbs on the left, pedals and the
 * drift/item buttons on the right. Each flag is a held button, not an event —
 * the UI reports the whole state on every press and release, and the race
 * loop reads the latest sample, so a dropped report costs one tick and
 * repairs itself exactly like a network sample does.
 */
data class TouchDriveState(
    val steerLeft: Boolean = false,
    val steerRight: Boolean = false,
    val gas: Boolean = false,
    val brake: Boolean = false,
    val drift: Boolean = false,
    val item: Boolean = false,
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
            // Both thumbs down at once is a panic, not a direction.
            steering = (if (steerRight) 1f else 0f) + (if (steerLeft) -1f else 0f),
            brake = if (brake) 1f else 0f,
            drift = drift,
            itemUse = item,
        )

    /**
     * Encode as the [ControllerInput] every other input source (network
     * phones, gamepads) produces, so the race loop has exactly one input
     * shape to read. Steering rides the left-stick X axis, gas and brake the
     * trigger axes, drift the right shoulder and item the A button — the
     * slots [GameInputLoop.normalize] already maps, so the round trip
     * through it reproduces [toKartControl].
     */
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
        return ControllerInput(playerId = playerId, seq = seq, buttons = buttons, axes = axes)
    }
}
