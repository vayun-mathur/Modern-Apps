package com.vayunmathur.library.ml

import android.content.res.AssetManager

/**
 * On-device always-on voice activity detector for Rewind: Silero VAD v5 (16 kHz branch, graph id
 * 32) running on the host CPU inside `libmodelrunner.so`.
 *
 * Loads `silero_vad_v5.maml` from APK assets via [inAssets] using an uncompressed
 * `AssetFileDescriptor` (`noCompress += "maml"` in the hosting app). Construction never throws:
 * missing/compressed assets or an absent native library leave [isAvailable] false, [probability]
 * returning null, and [isSpeech] returning false.
 *
 * Thread-safe against concurrent [close]: native calls and [close] serialise on an internal lock.
 */
class VadHandle private constructor(
    private val source: String,
    val threshold: Float = DEFAULT_THRESHOLD,
) : MlHandle(MlNative::destroySileroVad) {
    private val callLock = Any()

    /**
     * Step Silero VAD v5 over one 16 kHz mono float32 PCM frame ([WINDOW_SAMPLES] = 512 samples),
     * advancing the carried 64-sample audio context and 128-dim LSTM state, and return speech
     * probability in `0f..1f` — or null when unavailable, on wrong frame length, or on error.
     */
    fun probability(pcm: FloatArray): Float? =
        synchronized(callLock) {
            if (handle == 0L || pcm.size != WINDOW_SAMPLES) {
                null
            } else {
                val prob = MlNative.sileroVadStep(handle, pcm)
                if (prob < 0f || prob.isNaN()) null else prob
            }
        }

    /**
     * Classify one 512-sample 16 kHz mono float32 PCM frame as speech (`probability >= threshold`).
     * Returns false when unavailable or on wrong frame length.
     */
    fun isSpeech(pcm: FloatArray): Boolean = (probability(pcm) ?: return false) >= threshold

    /** Reset the 64-sample audio context and LSTM hidden/cell state for a fresh capture session. */
    fun reset() {
        synchronized(callLock) {
            if (handle != 0L) {
                MlNative.resetSileroVad(handle)
            }
        }
    }

    override fun close() {
        synchronized(callLock) {
            super.close()
        }
    }

    override fun toString(): String = "silero-vad-v5 from $source"

    companion object {
        private const val TAG = "VadHandle"

        /** Audio sample rate expected by the 16 kHz Silero VAD v5 branch. */
        const val SAMPLE_RATE = 16_000

        /** PCM frame length per streaming step (32 ms at 16 kHz). */
        const val WINDOW_SAMPLES = 512

        /** Carried trailing context prepended before each 512-sample frame. */
        const val CONTEXT_SAMPLES = 64

        /** Default speech probability threshold matching sherpa-onnx's Silero VAD config. */
        const val DEFAULT_THRESHOLD = 0.5f

        /** Default asset directory holding Rewind `.maml` graphs. */
        const val ASSET_DIR = "rewind-models"

        /** Silero VAD v5 `.maml` filename (graph id 32). */
        const val GRAPH = "silero_vad_v5.maml"

        /** Inert unavailable handle (no assets loaded). */
        fun create(): VadHandle = VadHandle("none")

        /**
         * Open `silero_vad_v5.maml` from [assets] under [dir] and bring up the native CPU Silero
         * VAD v5 handle. Returns an unavailable handle if the asset is missing, compressed, or
         * malformed, or if `libmodelrunner.so` did not load.
         */
        fun inAssets(
            assets: AssetManager,
            dir: String = ASSET_DIR,
            threshold: Float = DEFAULT_THRESHOLD,
        ): VadHandle =
            VadHandle("the APK's $dir/$GRAPH", threshold).apply {
                val path = "$dir/$GRAPH"
                handle =
                    load(TAG, path) {
                        createFromAsset(assets, path, MlNative::createSileroVad)
                    }
            }
    }
}
