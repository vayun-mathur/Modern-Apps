package com.vayunmathur.games.kart.domain

import com.vayunmathur.sdk.controller.AXIS_BRAKE
import com.vayunmathur.sdk.controller.AXIS_LEFT_X
import com.vayunmathur.sdk.controller.AXIS_LEFT_Y
import com.vayunmathur.sdk.controller.AXIS_THROTTLE
import com.vayunmathur.sdk.controller.ControllerButton
import com.vayunmathur.sdk.controller.ControllerInput

/**
 * One tick of kart control, normalized and game-ready.
 */
data class KartControl(
    val throttle: Float = 0f,
    val steering: Float = 0f,
    val brake: Float = 0f,
    val drift: Boolean = false,
    val itemUse: Boolean = false,
    val itemBack: Boolean = false,
    val itemHold: Boolean = false,
    val lookBack: Boolean = false,
    val trick: Boolean = false,
    val pause: Boolean = false,
) {
    /** Shared constants and helpers for KartControl. */
    companion object {
        val NEUTRAL = KartControl()
    }
}

/**
 * The fan-in: network phones, touch controls, and local gamepads arrive as generic
 * [ControllerInput] and leave as one [KartControl] per player per tick.
 */
object GameInputLoop {
    /** Stick deflection below this is rest, not input. Matches the voxels move stick. */
    const val DEADZONE = 0.15f

    /** Merge one sample into kart control. */
    fun normalize(input: ControllerInput): KartControl {
        val axes = input.axes
        val stickX = axes.getOrElse(AXIS_LEFT_X) { 0f }
        val stickY = axes.getOrElse(AXIS_LEFT_Y) { 0f }
        val throttleAxis = axes.getOrElse(AXIS_THROTTLE) { 0f }
        val brakeAxis = axes.getOrElse(AXIS_BRAKE) { 0f }

        var steering = curve(stickX)
        if (steering == 0f) {
            if (input.isPressed(ControllerButton.DPAD_LEFT)) steering = -0.6f
            if (input.isPressed(ControllerButton.DPAD_RIGHT)) steering = 0.6f
        }
        val throttle =
            maxOf(
                curve(if (throttleAxis.isFinite()) throttleAxis.coerceIn(0f, 1f) else 0f),
                if (input.isPressed(ControllerButton.RIGHT_TRIGGER)) 1f else 0f,
                curve(-stickY),
            )
        val brake =
            maxOf(
                curve(if (brakeAxis.isFinite()) brakeAxis.coerceIn(0f, 1f) else 0f),
                if (input.isPressed(ControllerButton.B)) 1f else 0f,
                curve(stickY),
            )

        return KartControl(
            throttle = throttle.coerceIn(0f, 1f),
            steering = steering.coerceIn(-1f, 1f),
            brake = brake.coerceIn(0f, 1f),
            drift =
                input.isPressed(ControllerButton.RIGHT_SHOULDER) ||
                    input.isPressed(ControllerButton.LEFT_SHOULDER),
            itemUse = input.isPressed(ControllerButton.A),
            itemBack = input.isPressed(ControllerButton.Y),
            itemHold = input.isPressed(ControllerButton.LEFT_TRIGGER),
            lookBack = input.isPressed(ControllerButton.X),
            trick = input.isPressed(ControllerButton.RIGHT_SHOULDER),
            pause = input.isPressed(ControllerButton.START),
        )
    }

    /** The voxels stick curve: deadzone, then `0.2a + 0.8a^3`. */
    fun curve(v: Float): Float {
        if (!v.isFinite()) return 0f
        val a = kotlin.math.abs(v)
        if (a < DEADZONE) return 0f
        val t = ((a - DEADZONE) / (1f - DEADZONE)).coerceIn(0f, 1f)
        val shaped = 0.2f * t + 0.8f * t * t * t
        return if (v < 0f) -shaped else shaped
    }
}
