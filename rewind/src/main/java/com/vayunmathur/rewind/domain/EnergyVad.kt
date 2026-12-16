package com.vayunmathur.rewind.domain

import kotlin.math.sqrt

/**
 * Pure energy VAD gate (Phase 1 interim for Silero): RMS over a 16 kHz frame.
 * Speech when RMS at/above [threshold]; the pipeline feeds ASR/embedder only on
 * speech frames, so silence costs almost nothing. Silero replaces [isSpeech]
 * behind the same gate when its weights/runtime land.
 */
class EnergyVad(private val threshold: Double = 0.02) {
    fun isSpeech(frame: FloatArray): Boolean {
        if (frame.isEmpty()) return false
        var sum = 0.0
        for (sample in frame) sum += sample * sample
        return sqrt(sum / frame.size) >= threshold
    }
}

/** Splits a PCM stream into utterance turns on [pauseMs] of silence (400-700 ms band). Pure. */
class UtteranceSplitter(private val pauseMs: Long = 500) {
    private var silenceMs = 0L
    private var inSpeech = false

    /** Feed one frame; returns true when an utterance just ended. */
    fun accept(isSpeech: Boolean, frameMs: Long): Boolean {
        if (isSpeech) { inSpeech = true; silenceMs = 0; return false }
        if (!inSpeech) return false
        silenceMs += frameMs
        if (silenceMs >= pauseMs) { inSpeech = false; silenceMs = 0; return true }
        return false
    }
}
