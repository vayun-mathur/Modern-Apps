package com.vayunmathur.photos.domain

import kotlin.math.roundToInt

/** Aspect-ratio quick-chips for video cropping. */
enum class VideoCropAspect(val aspectRatio: Float?) {
    Free(null),
    Square(1f),
    Landscape16x9(16f / 9f),
    Portrait9x16(9f / 16f),
}

/** Export target resolution (short-side pixels) for Advanced video export. */
enum class VideoExportResolution(val shortSidePx: Int?) {
    Original(null),
    P1080(1080),
    P720(720),
}

/** Normalized [0, 1] crop bounds in top-left image coordinates. */
data class NormalizedCropRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

const val VIDEO_MIN_SPEED: Float = 0.5f
const val VIDEO_MAX_SPEED: Float = 2.0f
const val VIDEO_TRIM_NUDGE_MS: Long = 100L
const val VIDEO_MIN_TRIM_SPAN_MS: Long = 100L
private const val VIDEO_MIN_CROP_FRACTION: Float = 0.15f
private const val FULL_TURN_DEG: Int = 360
private const val QUARTER_TURN_DEG: Int = 90

val VIDEO_SPEED_PRESETS: List<Float> = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

/** Clamps playback speed into the supported [0.5, 2.0] range. */
fun clampPlaybackSpeed(speed: Float): Float =
    if (speed.isFinite()) speed.coerceIn(VIDEO_MIN_SPEED, VIDEO_MAX_SPEED) else 1f

/** Steps a 90-degree rotation clockwise or counter-clockwise, normalized to 0/90/180/270. */
fun nextRotation90(currentDegrees: Int, clockwise: Boolean = true): Int {
    val delta = if (clockwise) QUARTER_TURN_DEG else -QUARTER_TURN_DEG
    return ((currentDegrees + delta) % FULL_TURN_DEG + FULL_TURN_DEG) % FULL_TURN_DEG
}

/**
 * Computes a centered maximal normalized crop rectangle inside a video of
 * [videoAspect] (width / height) matching [targetAspect]. Returns null for Free.
 */
fun computeAspectCropRect(targetAspect: Float?, videoAspect: Float): NormalizedCropRect? {
    if (targetAspect == null || !targetAspect.isFinite() || targetAspect <= 0f) return null
    val srcAspect = if (videoAspect.isFinite() && videoAspect > 0f) videoAspect else (16f / 9f)
    return if (targetAspect < srcAspect) {
        val w = (targetAspect / srcAspect).coerceIn(VIDEO_MIN_CROP_FRACTION, 1f)
        val margin = (1f - w) / 2f
        NormalizedCropRect(left = margin, top = 0f, right = 1f - margin, bottom = 1f)
    } else {
        val h = (srcAspect / targetAspect).coerceIn(VIDEO_MIN_CROP_FRACTION, 1f)
        val margin = (1f - h) / 2f
        NormalizedCropRect(left = 0f, top = margin, right = 1f, bottom = 1f - margin)
    }
}

/** Clamps [startMs]..[endMs] into [0, durationMs] with start <= end. */
fun clampTrimRange(startMs: Long, endMs: Long, durationMs: Long): Pair<Long, Long> {
    val d = durationMs.coerceAtLeast(0L)
    val start = startMs.coerceIn(0L, d)
    val end = endMs.coerceIn(start, d)
    return start to end
}

/** Nudges trim start by [deltaMs] while keeping at least [minSpanMs] before [endMs]. */
fun nudgeTrimStart(
    startMs: Long,
    endMs: Long,
    durationMs: Long,
    deltaMs: Long,
    minSpanMs: Long = VIDEO_MIN_TRIM_SPAN_MS,
): Pair<Long, Long> {
    val d = durationMs.coerceAtLeast(0L)
    if (d == 0L) return 0L to 0L
    val clampedEnd = (if (endMs > 0L) endMs else d).coerceIn(0L, d)
    val maxStart = (clampedEnd - minSpanMs).coerceAtLeast(0L)
    val newStart = (startMs + deltaMs).coerceIn(0L, maxStart)
    return newStart to clampedEnd
}

/** Nudges trim end by [deltaMs] while keeping at least [minSpanMs] after [startMs]. */
fun nudgeTrimEnd(
    startMs: Long,
    endMs: Long,
    durationMs: Long,
    deltaMs: Long,
    minSpanMs: Long = VIDEO_MIN_TRIM_SPAN_MS,
): Pair<Long, Long> {
    val d = durationMs.coerceAtLeast(0L)
    if (d == 0L) return 0L to 0L
    val clampedStart = startMs.coerceIn(0L, d)
    val currentEnd = (if (endMs > 0L) endMs else d).coerceIn(clampedStart, d)
    val minEnd = (clampedStart + minSpanMs).coerceAtMost(d)
    val newEnd = (currentEnd + deltaMs).coerceIn(minEnd, d)
    return clampedStart to newEnd
}

/** Formats milliseconds with tenths precision (`m:ss.t` or `h:mm:ss.t`) for fine trim controls. */
fun formatVideoTimeTenths(ms: Long): String {
    val clamped = ms.coerceAtLeast(0L)
    val totalTenths = clamped / 100L
    val tenths = (totalTenths % 10L).toInt()
    val totalSeconds = totalTenths / 10L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d.%d".format(hours, minutes, seconds, tenths)
    } else {
        "%d:%02d.%d".format(minutes, seconds, tenths)
    }
}

/** Formats a playback speed multiplier cleanly (e.g., `0.5×`, `0.75×`, `1×`, `1.5×`, `2×`). */
fun formatSpeedLabel(speed: Float): String {
    val hundredths = (clampPlaybackSpeed(speed) * 100f).roundToInt()
    return when {
        hundredths % 100 == 0 -> "${hundredths / 100}×"
        hundredths % 10 == 0 -> "${hundredths / 100}.${(hundredths / 10) % 10}×"
        else -> "${hundredths / 100}.%02d×".format(hundredths % 100)
    }
}
