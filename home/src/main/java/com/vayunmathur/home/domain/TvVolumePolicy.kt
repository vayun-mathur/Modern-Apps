package com.vayunmathur.home.domain

import kotlin.math.abs

/** How the TV endpoint can honestly actuate one volume/mute command. */
enum class TvVolumeStrategy {
    /** Variable-volume output: set the music stream volume directly. */
    STREAM_VOLUME,

    /**
     * Fixed-volume output with a volume-key path: step the downstream
     * HDMI-CEC system-audio volume with bounded volume key events.
     */
    CEC_STEPS,

    /**
     * Fixed-volume output with no usable volume-key path: attempt nothing
     * that cannot happen; the hub read-back reports the real state.
     */
    READBACK_ONLY,
}

/**
 * Pure fixed-volume decisions for the hub TV endpoint. Android calls (the
 * `isVolumeFixed` probe, key-event transport, mute read-back) stay in
 * `platform/TvEndpointController`; this object only decides, from facts the
 * platform measured, what one command should do.
 */
object TvVolumePolicy {
    /**
     * Most CEC volume steps one command may send. CEC key presses are slow
     * bus events a downstream TV/amp can drop when flooded, and one slider
     * commit must never become dozens of blind presses: a large jump moves
     * this many steps and the read-back (not the request) reports the rest.
     */
    const val MAX_CEC_STEPS: Int = 10

    /** The strategy for one command, from measured device facts. */
    fun strategy(
        isVolumeFixed: Boolean,
        cecAvailable: Boolean,
    ): TvVolumeStrategy =
        when {
            !isVolumeFixed -> TvVolumeStrategy.STREAM_VOLUME
            cecAvailable -> TvVolumeStrategy.CEC_STEPS
            else -> TvVolumeStrategy.READBACK_ONLY
        }

    /**
     * Signed CEC step count for a level change: the stream-index distance
     * between [currentLevel] and [requestedLevel] (Matter 0..254 over a
     * 0..[streamMax] stream), clamped to +/-[MAX_CEC_STEPS]. Positive steps
     * volume up, negative steps volume down, zero sends nothing.
     */
    fun cecSteps(
        currentLevel: Int,
        requestedLevel: Int,
        streamMax: Int,
    ): Int {
        if (streamMax <= 0) return 0
        val current = LevelScale.matterToStream(currentLevel, streamMax)
        val target = LevelScale.matterToStream(requestedLevel, streamMax)
        return (target - current).coerceIn(-MAX_CEC_STEPS, MAX_CEC_STEPS)
    }

    /** Absolute number of key events [cecSteps] will send. */
    fun cecStepCount(
        currentLevel: Int,
        requestedLevel: Int,
        streamMax: Int,
    ): Int = abs(cecSteps(currentLevel, requestedLevel, streamMax))

    /**
     * Whether one mute key event should be sent for an on/off request. A
     * CEC mute key toggles, so it is sent only when it moves the (best
     * known) mute state toward the request: off while sounding, or on
     * while muted. Sending it when already in the requested state would
     * toggle the downstream device the wrong way.
     */
    fun shouldSendCecMute(
        requestedOn: Boolean,
        currentlyMuted: Boolean,
    ): Boolean = requestedOn == currentlyMuted

    /**
     * Whether a stream mute/unmute just attempted under the stream-volume
     * strategy must fall back to one CEC mute key. The stream read-back is
     * the judge, symmetric with the level path's unapplied-set detection:
     * on means unmuted and off means muted, so a read-back that still shows
     * the opposite means `ADJUST_MUTE`/`ADJUST_UNMUTE` did not take (the
     * output behaves fixed even though `isVolumeFixed` said variable) and
     * the CEC toggle — which moves the known mute state toward the request
     * exactly in that case — is the remaining path.
     */
    fun shouldFallbackToCecMute(
        requestedOn: Boolean,
        mutedAfterStreamAttempt: Boolean,
    ): Boolean = shouldSendCecMute(requestedOn, mutedAfterStreamAttempt)
}
