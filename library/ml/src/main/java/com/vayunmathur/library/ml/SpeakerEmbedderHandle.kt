package com.vayunmathur.library.ml

import android.content.res.AssetManager

/**
 * On-device per-utterance speaker embedding for Rewind: 3D-Speaker ERes2Net (192-dim, VoxCeleb
 * 16 kHz) on the Vulkan compute runtime with host-CPU Kaldi fbank, global-mean CMVN, unbiased
 * temporal statistics pooling, and `seg_1` projection.
 *
 * Loads `eres2net.maml` from APK assets via [inAssets], streaming weights from an uncompressed
 * `AssetFileDescriptor` (`noCompress += "maml"` in the hosting app). Construction never throws:
 * missing/compressed assets, an absent native library, or a device without Vulkan fp16 compute
 * leave [isAvailable] false and [embed] returning null.
 *
 * Called once per completed utterance turn — never continuously (energy budget). Thread-safe
 * against concurrent [close]: native calls and [close] serialise on an internal lock.
 */
class SpeakerEmbedderHandle private constructor(
    private val source: String,
) : MlHandle(MlNative::destroySpeakerEmbedder) {
    private val callLock = Any()

    /**
     * Compute the 192-dim speaker embedding for 16 kHz mono float32 [pcm] (`[-1, 1]`), or null
     * when unavailable, shorter than [MIN_SAMPLES], or on native failure. Clips longer than
     * [MAX_SAMPLES] are truncated to their leading 10 s natively. The returned vector is
     * unnormalised (matching `sherpa-onnx`); compare with cosine similarity.
     */
    fun embed(pcm: FloatArray): FloatArray? =
        synchronized(callLock) {
            if (handle == 0L || pcm.size < MIN_SAMPLES) {
                null
            } else {
                val out = MlNative.embedSpeaker(handle, pcm)
                if (out != null && out.size == EMBEDDING_DIM) out else null
            }
        }

    override fun close() {
        synchronized(callLock) {
            super.close()
        }
    }

    override fun toString(): String = "eres2net-192 from $source"

    companion object {
        private const val TAG = "SpeakerEmbedderHandle"

        /** Length of the speaker embedding emitted by 3D-Speaker ERes2Net. */
        const val EMBEDDING_DIM = 192

        /** Audio sample rate expected by the Kaldi fbank front end (16 kHz mono). */
        const val SAMPLE_RATE = 16_000

        /** Minimum 16 kHz samples needed for unbiased temporal std (9 fbank frames, 85 ms). */
        const val MIN_SAMPLES = 1_360

        /** Maximum 16 kHz samples processed per utterance (10 s cap for bounded GPU arena). */
        const val MAX_SAMPLES = 160_000

        /** Default asset directory holding `eres2net.maml`. */
        const val ASSET_DIR = "rewind-models"

        /** ERes2Net `.maml` filename (graph id 31). */
        const val GRAPH = "eres2net.maml"

        /** Inert unavailable handle (no assets loaded). */
        fun create(): SpeakerEmbedderHandle = SpeakerEmbedderHandle("none")

        /**
         * Open `eres2net.maml` from [assets] under [dir] and bring up the native speaker embedder.
         *
         * Returns an unavailable handle (`isAvailable == false`) if the asset is missing,
         * compressed, malformed, or if Vulkan fp16 compute is unavailable.
         */
        fun inAssets(
            assets: AssetManager,
            dir: String = ASSET_DIR,
        ): SpeakerEmbedderHandle {
            val path = "$dir/$GRAPH"
            val instance = SpeakerEmbedderHandle("the APK's $path")
            instance.handle =
                load(TAG, path) {
                    createFromAsset(assets, path, MlNative::createSpeakerEmbedder)
                }
            return instance
        }
    }
}
