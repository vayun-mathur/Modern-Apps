package com.vayunmathur.library.ml

/**
 * Phase-0 bench handle for the Rewind pipeline: always-on voice activity detection.
 * Target model: Silero VAD (~2 MB). Weights are NOT vendored yet (Phase 0 licence/format
 * check pending), so [isAvailable] is false and [isSpeech] returns false. The API is the
 * contract the native graph must satisfy: 16 kHz mono PCM frames, stateful across chunks.
 */
class VadHandle private constructor() : MlHandle({}) {
    fun isSpeech(pcm: FloatArray): Boolean = false
    companion object {
        const val SAMPLE_RATE = 16000
        fun create(): VadHandle = VadHandle()
    }
}
