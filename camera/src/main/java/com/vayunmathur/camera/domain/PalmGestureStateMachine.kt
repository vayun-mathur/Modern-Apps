package com.vayunmathur.camera.domain

import kotlin.math.hypot

/**
 * One open-palm candidate observed in an upright preview analysis frame (normalized `0..1`
 * coordinates, Android-free so the state machine is pure JVM-testable).
 */
data class PalmObservation(
    val score: Float,
    val centerX: Float,
    val centerY: Float,
    val palmPx: Float,
    val handSize: Float,
    val upright: Float,
    val isOpenPalm: Boolean,
)

/** Tuning parameters for [PalmGestureStateMachine]. */
data class PalmGestureConfig(
    /** Continuous open-palm hold required before firing the 3-second countdown (ms). */
    val holdDurationMs: Long = HOLD_DURATION_MS,
    /** Brief single-frame drop grace (ms) so hand jitter does not reset hold progress. */
    val dropGraceMs: Long = DROP_GRACE_MS,
    /** Post-trigger cooldown (ms) preventing double triggers before capture settles. */
    val cooldownMs: Long = COOLDOWN_MS,
    /** Minimum detector confidence (`0..1`). */
    val minScore: Float = DEFAULT_MIN_SCORE,
    /** Minimum palm length (wrist to middle MCP) in analysis bitmap pixels. */
    val minPalmPx: Float = DEFAULT_MIN_PALM_PX,
    /** Minimum upright cosine (`0.5` = fingers within 60 degrees of straight up). */
    val minUpright: Float = DEFAULT_MIN_UPRIGHT,
    /** Maximum frame-to-frame center displacement, in hand sizes, to continue the same hold. */
    val maxJumpInHandSizes: Float = DEFAULT_MAX_JUMP,
) {
    /** Default tuning constants for the open-palm selfie trigger. */
    companion object {
        const val HOLD_DURATION_MS: Long = 500L
        const val DROP_GRACE_MS: Long = 180L
        const val COOLDOWN_MS: Long = 2000L
        const val DEFAULT_MIN_SCORE: Float = 0.65f
        const val DEFAULT_MIN_PALM_PX: Float = 14f
        const val DEFAULT_MIN_UPRIGHT: Float = 0.5f
        const val DEFAULT_MAX_JUMP: Float = 1.0f
    }
}

/** Per-frame UI and trigger output of [PalmGestureStateMachine]. */
data class PalmGestureSnapshot(
    /** True while an open palm hold is actively tracking (including brief drop grace). */
    val detected: Boolean,
    /** Normalized hold progress in `0f..1f` (`0` when idle, `1` on trigger). */
    val progress: Float,
    /** True on the exact frame the hold reaches [PalmGestureConfig.holdDurationMs]. */
    val triggered: Boolean,
)

/**
 * Pure, deterministic hold-to-trigger state machine for the offline open-palm selfie timer.
 *
 * Tracks continuous open-palm presence for [PalmGestureConfig.holdDurationMs] (~0.5 s) with brief
 * single-frame jitter tolerance ([PalmGestureConfig.dropGraceMs]). Once triggered, enters cooldown
 * and suppresses all detections while a countdown or capture is active (`busy = true`), resetting
 * cleanly once capture finishes ([onCaptureCompleted]).
 */
class PalmGestureStateMachine(
    private val config: PalmGestureConfig = PalmGestureConfig(),
) {
    private var holdStartMs: Long = UNSET
    private var lastHitMs: Long = UNSET
    private var missSinceMs: Long = UNSET
    private var lastX: Float = 0f
    private var lastY: Float = 0f
    private var cooldownUntilMs: Long = Long.MIN_VALUE

    /** Whether [obs] qualifies as an intentional upright open palm. */
    fun qualifies(obs: PalmObservation): Boolean =
        obs.isOpenPalm &&
            obs.score >= config.minScore &&
            obs.palmPx >= config.minPalmPx &&
            obs.upright >= config.minUpright

    /**
     * Advance the state machine with one analyzed frame at monotonic [nowMs].
     *
     * @param busy true while a shutter countdown, still capture, or burst is currently in flight.
     */
    fun onFrame(
        nowMs: Long,
        observations: List<PalmObservation>,
        busy: Boolean = false,
    ): PalmGestureSnapshot {
        if (busy) {
            clearHold()
            return IDLE
        }
        if (nowMs < cooldownUntilMs) {
            clearHold()
            return IDLE
        }
        val best = observations.asSequence().filter(::qualifies).maxByOrNull { it.score }
        if (best == null) {
            return handleMiss(nowMs)
        }
        return handleHit(nowMs, best)
    }

    /** Clears active hold and cooldown cleanly when a triggered capture finishes. */
    fun onCaptureCompleted() {
        clearHold()
        cooldownUntilMs = Long.MIN_VALUE
    }

    /** Resets all state (e.g. when toggled off, mode switched, or orientation changed). */
    fun reset() {
        clearHold()
        cooldownUntilMs = Long.MIN_VALUE
    }

    private fun handleMiss(nowMs: Long): PalmGestureSnapshot {
        if (holdStartMs == UNSET) return IDLE
        if (missSinceMs == UNSET) {
            missSinceMs = nowMs
        }
        val elapsedSinceHit = nowMs - lastHitMs
        if (elapsedSinceHit in 0..config.dropGraceMs) {
            val heldMs = (lastHitMs - holdStartMs).coerceAtLeast(0L)
            return PalmGestureSnapshot(
                detected = true,
                progress = progressFor(heldMs),
                triggered = false,
            )
        }
        clearHold()
        return IDLE
    }

    private fun handleHit(
        nowMs: Long,
        best: PalmObservation,
    ): PalmGestureSnapshot {
        val gapMs = if (lastHitMs == UNSET) Long.MAX_VALUE else nowMs - lastHitMs
        val graceOk =
            if (missSinceMs == UNSET) {
                gapMs in 0..MAX_CONTIGUOUS_FRAME_GAP_MS
            } else {
                nowMs >= missSinceMs && nowMs - missSinceMs <= config.dropGraceMs
            }
        val sameHold = holdStartMs != UNSET && graceOk && withinJump(best)
        if (!sameHold) {
            holdStartMs = nowMs
        }
        missSinceMs = UNSET
        lastHitMs = nowMs
        lastX = best.centerX
        lastY = best.centerY

        val heldMs = (nowMs - holdStartMs).coerceAtLeast(0L)
        if (heldMs >= config.holdDurationMs) {
            clearHold()
            cooldownUntilMs = nowMs + config.cooldownMs
            return PalmGestureSnapshot(detected = true, progress = 1f, triggered = true)
        }
        return PalmGestureSnapshot(
            detected = true,
            progress = progressFor(heldMs),
            triggered = false,
        )
    }

    private fun withinJump(obs: PalmObservation): Boolean {
        val limit = obs.handSize.coerceAtLeast(MIN_HAND_SIZE_FOR_JUMP) * config.maxJumpInHandSizes
        return hypot(obs.centerX - lastX, obs.centerY - lastY) <= limit
    }

    private fun progressFor(heldMs: Long): Float {
        if (config.holdDurationMs <= 0L) return 1f
        return (heldMs.toFloat() / config.holdDurationMs.toFloat()).coerceIn(0f, 1f)
    }

    private fun clearHold() {
        holdStartMs = UNSET
        lastHitMs = UNSET
        missSinceMs = UNSET
    }

    /** Shared constants and idle snapshot. */
    companion object {
        private const val UNSET = -1L
        private const val MIN_HAND_SIZE_FOR_JUMP = 0.08f
        private const val MAX_CONTIGUOUS_FRAME_GAP_MS = 1000L
        val IDLE = PalmGestureSnapshot(detected = false, progress = 0f, triggered = false)
    }
}
