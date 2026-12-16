package com.vayunmathur.library.ml

/**
 * Phase-0 bench handle: per-utterance speaker embedding for Rewind diarization.
 * Target: 3D-Speaker ERes2Net (192-dim, pinned in rewind-models.json).
 * Weights are NOT vendored yet, so [isAvailable] is false and [embed] returns null.
 * Called once per utterance turn only — never continuously (energy budget).
 */
class SpeakerEmbedderHandle private constructor() : MlHandle({}) {
    fun embed(pcm: FloatArray): FloatArray? = null
    companion object {
        const val EMBEDDING_DIM = 192
        fun create(): SpeakerEmbedderHandle = SpeakerEmbedderHandle()
    }
}
