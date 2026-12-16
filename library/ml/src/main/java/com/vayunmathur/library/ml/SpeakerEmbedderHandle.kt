package com.vayunmathur.library.ml

/**
 * Phase-0 bench handle: per-utterance speaker embedding for Rewind diarization.
 * Target: WeSpeaker ResNet34-LM FP16 (256-dim), fallback 3D-Speaker / TitaNet INT8.
 * Weights are NOT vendored yet, so [isAvailable] is false and [embed] returns null.
 * Called once per utterance turn only — never continuously (energy budget).
 */
class SpeakerEmbedderHandle private constructor() : MlHandle({}) {
    fun embed(pcm: FloatArray): FloatArray? = null
    companion object {
        const val EMBEDDING_DIM = 256
        fun create(): SpeakerEmbedderHandle = SpeakerEmbedderHandle()
    }
}
