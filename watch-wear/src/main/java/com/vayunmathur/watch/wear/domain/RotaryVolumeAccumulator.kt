package com.vayunmathur.watch.wear.domain

import com.vayunmathur.library.wearlink.mediacontrols.rotaryVolumeDelta

/**
 * Pure accumulator translating Wear OS rotary scroll input into discrete
 * signed volume steps.
 *
 * Matches stock Wear OS Media Controls (`RotaryVolumeControls`): positive
 * `RotaryScrollEvent.verticalScrollPixels` maps to positive volume steps
 * (`+1`) and negative `verticalScrollPixels` maps to negative volume steps
 * (`-1`). Android's `RotaryEncoderInputMapper` already flips
 * `MotionEvent.AXIS_SCROLL` when the watch display is rotated 180 degrees
 * for opposite-wrist/crown orientation, so no wrist-orientation check is
 * applied here. Reversing direction clears any partial remainder so
 * opposing turns respond immediately.
 */
class RotaryVolumeAccumulator(
    private val detentPx: Float = DEFAULT_DETENT_PX,
) {
    private var accumulatedPx = 0f

    /** Feeds Compose [verticalScrollPixels] and returns the signed volume delta (0 when below threshold). */
    fun onVerticalScrollPixels(verticalScrollPixels: Float): Int {
        if (verticalScrollPixels == 0f || !verticalScrollPixels.isFinite() || detentPx <= 0f) return 0
        if (verticalScrollPixels * accumulatedPx < 0f) {
            accumulatedPx = 0f
        }
        accumulatedPx += verticalScrollPixels
        val rawSteps = (accumulatedPx / detentPx).toInt()
        if (rawSteps == 0) return 0
        accumulatedPx -= rawSteps * detentPx
        return rotaryVolumeDelta(rawSteps)
    }

    /**
     * Feeds raw Android `MotionEvent.AXIS_SCROLL` scaled by [verticalScrollFactorPx],
     * matching `AndroidComposeView`'s `verticalScrollPixels = -axisScroll * scrollFactor`.
     */
    fun onAxisScroll(
        axisScroll: Float,
        verticalScrollFactorPx: Float,
    ): Int {
        if (axisScroll == 0f || !axisScroll.isFinite() || verticalScrollFactorPx <= 0f) return 0
        return onVerticalScrollPixels(-axisScroll * verticalScrollFactorPx)
    }

    /** Clears any accumulated partial detent (e.g. when returning to Now Playing). */
    fun reset() {
        accumulatedPx = 0f
    }

    /** Default detent thresholds for [RotaryVolumeAccumulator]. */
    companion object {
        /** Default detent threshold (~24dp at 320dpi Pixel Watch density). */
        const val DEFAULT_DETENT_PX = 48f
    }
}
