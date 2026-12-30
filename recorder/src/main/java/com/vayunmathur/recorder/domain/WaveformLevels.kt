package com.vayunmathur.recorder.domain

import kotlin.math.sqrt

/** Maximum raw value returned by `MediaRecorder.getMaxAmplitude()`. */
const val MAX_RAW_AMPLITUDE = 32_767

/** Minimum normalized bar height so quiet rooms still show a live moving baseline. */
const val MIN_WAVEFORM_LEVEL = 0.06f

/** Maximum normalized bar height for peak microphone amplitude. */
const val MAX_WAVEFORM_LEVEL = 1.0f

/** Default number of bars held in the scrolling live waveform window. */
const val DEFAULT_WAVEFORM_BARS = 64

/**
 * Maps a raw 16-bit microphone amplitude (`0..32767`) onto a smooth perceptual
 * bar level in [MIN_WAVEFORM_LEVEL]..[MAX_WAVEFORM_LEVEL] using a square-root
 * response so quiet speech shows clear motion while peaks hit full height.
 */
fun normalizeAmplitude(raw: Int): Float {
    val clamped = raw.coerceIn(0, MAX_RAW_AMPLITUDE)
    val linear = clamped.toFloat() / MAX_RAW_AMPLITUDE.toFloat()
    val perceptual = sqrt(linear)
    val scaled = MIN_WAVEFORM_LEVEL + (MAX_WAVEFORM_LEVEL - MIN_WAVEFORM_LEVEL) * perceptual
    return scaled.coerceIn(MIN_WAVEFORM_LEVEL, MAX_WAVEFORM_LEVEL)
}

/**
 * Appends [sample] (clamped to `0f..1f`) to the end of [levels], dropping the
 * oldest leading entries so the returned scrolling window holds at most [maxBars].
 */
fun appendWaveformSample(
    levels: List<Float>,
    sample: Float,
    maxBars: Int = DEFAULT_WAVEFORM_BARS,
): List<Float> {
    if (maxBars <= 0) return emptyList()
    val clamped = sample.coerceIn(0f, MAX_WAVEFORM_LEVEL)
    val keep = maxBars - 1
    val tail = if (levels.size > keep) levels.takeLast(keep) else levels
    return tail + clamped
}

/** Immutable scrolling buffer of recent normalized microphone waveform bars. */
data class WaveformBuffer(
    val levels: List<Float> = emptyList(),
    val maxBars: Int = DEFAULT_WAVEFORM_BARS,
) {
    /** Returns a new buffer with [sample] appended and oldest bars evicted past [maxBars]. */
    fun append(sample: Float): WaveformBuffer = copy(levels = appendWaveformSample(levels, sample, maxBars))

    /** Returns an empty buffer keeping the same [maxBars] capacity. */
    fun clear(): WaveformBuffer = copy(levels = emptyList())
}
