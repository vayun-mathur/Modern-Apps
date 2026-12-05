package com.vayunmathur.camera.domain

import kotlin.math.ceil
import kotlin.math.roundToLong

/**
 * Presentation timing for a Motion Photo clip, derived from the ring
 * buffer's actual capture timestamps rather than a single uniform rate.
 *
 * The previous encoding stamped frame `i` at `i * 1s / fps`, where `fps`
 * was the average rate rounded to an integer and clamped to 5..30.
 * Frames are not delivered uniformly — the analysis conversion shares a
 * single-thread executor with the QR scanner, so copies arrive in
 * bursts with gaps — and any real rate outside the clamp (a slow
 * analysis stream below 5 fps, a fast one above 30) stretched or
 * compressed the whole clip: the same captured span played back over a
 * different duration, which reads as slow motion (or fast motion).
 * Stamping each frame at its captured offset makes the MP4's sample
 * timing equal the captured timing by construction, whatever rate the
 * frames actually arrived at.
 *
 * Pure arithmetic over nanosecond timestamps — no Android, no IO.
 */
object MotionClipTiming {

    /** One clip's timing: per-frame PTS (µs, first frame at 0), total
     * duration (µs, last frame's PTS plus one frame interval), and the
     * average frame rate to declare to the encoder as a hint. */
    data class Timing(
        val ptsUs: List<Long>,
        val durationUs: Long,
        val frameRate: Int,
    )

    private const val NANOS_PER_MICRO = 1_000L
    private const val MICROS_PER_SECOND = 1_000_000.0
    private const val MIN_FRAME_RATE = 1
    private const val MAX_FRAME_RATE = 60

    /**
     * Timing for frames captured at [timestampsNs] (monotonic sensor
     * timestamps, in capture order), or null when a clip cannot be
     * timed (fewer than two frames, or no positive span to spread them
     * over and no order to fall back on).
     */
    fun fromTimestamps(timestampsNs: List<Long>): Timing? {
        if (timestampsNs.size < 2) return null
        val first = timestampsNs.first()
        // Offsets from the first frame; a non-monotonic sample (a clock
        // reset across a session rebind) is pinned to its predecessor
        // so PTS never runs backwards in the muxed file.
        val ptsUs = ArrayList<Long>(timestampsNs.size)
        var previous = 0L
        for (timestamp in timestampsNs) {
            val offset = ((timestamp - first) / NANOS_PER_MICRO).coerceAtLeast(previous)
            ptsUs.add(offset)
            previous = offset
        }
        val spanUs = ptsUs.last()
        if (spanUs <= 0L) return null
        // The last frame displays for one average interval, so the
        // clip's duration is the captured span plus that interval:
        // (span / (n - 1)) per frame, times n frames.
        val intervalUs = (spanUs.toDouble() / (timestampsNs.size - 1)).roundToLong()
        val frameRate = ceil(MICROS_PER_SECOND / intervalUs.coerceAtLeast(1L).toDouble())
            .toInt()
            .coerceIn(MIN_FRAME_RATE, MAX_FRAME_RATE)
        return Timing(
            ptsUs = ptsUs,
            durationUs = spanUs + intervalUs,
            frameRate = frameRate,
        )
    }
}
