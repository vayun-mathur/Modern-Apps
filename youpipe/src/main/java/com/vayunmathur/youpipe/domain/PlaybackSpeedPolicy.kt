package com.vayunmathur.youpipe.domain

import kotlin.math.roundToInt

/**
 * Pure playback-speed quantization and stepping rules for YouPipe.
 *
 * Speed is always bounded to [MIN_SPEED]..[MAX_SPEED] in fixed [STEP] (0.05x)
 * increments, and audio pitch is always kept at normal (1.0x).
 */
object PlaybackSpeedPolicy {
    const val MIN_SPEED: Float = 0.25f
    const val MAX_SPEED: Float = 2.0f
    const val DEFAULT_SPEED: Float = 1.0f
    const val STEP: Float = 0.05f
    const val NORMAL_PITCH: Float = 1.0f

    /** Internal tick count for Compose `Slider(steps = ...)` over [MIN_SPEED]..[MAX_SPEED] at [STEP]. */
    const val SLIDER_STEPS: Int = 34 // (2.00 - 0.25) / 0.05 - 1 = 35 intervals - 1

    /** Snaps [raw] to the nearest [STEP] (0.05x) multiple clamped to [MIN_SPEED]..[MAX_SPEED]. */
    fun snap(raw: Float): Float {
        if (!raw.isFinite()) return DEFAULT_SPEED
        val clamped = raw.coerceIn(MIN_SPEED, MAX_SPEED)
        val stepsFromZero = (clamped * 20f).roundToInt()
        val hundredths = (stepsFromZero * 5).coerceIn(25, 200)
        return hundredths / 100f
    }

    /** Steps [current] by [deltaSteps] multiples of [STEP], clamped to [MIN_SPEED]..[MAX_SPEED]. */
    fun step(current: Float, deltaSteps: Int): Float {
        val baseSteps = (snap(current) * 20f).roundToInt()
        val nextSteps = (baseSteps + deltaSteps).coerceIn(5, 40)
        return (nextSteps * 5) / 100f
    }
}
