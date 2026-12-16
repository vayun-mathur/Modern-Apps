package com.vayunmathur.library.ml

import android.content.res.AssetManager

/**
 * On-device streaming English ASR for Rewind: sherpa-onnx Zipformer en-20M INT8 on the Vulkan
 * compute runtime.
 *
 * Loads `zipformer_encoder.maml`, `zipformer_decoder.maml`, and `zipformer_joiner.maml` from APK
 * assets via [inAssets], streaming weights from uncompressed `AssetFileDescriptor`s (`noCompress +=
 * "maml"` in the hosting app). Construction never throws: missing/compressed assets, an absent
 * native library, or a device without Vulkan fp16 compute leave [isAvailable] false and
 * [transcribeChunk] returning null.
 *
 * Not thread-safe: the native handle mutates its 10-layer streaming encoder caches per chunk, so
 * callers serialise [transcribeChunk], [acceptChunk], and [close].
 */
class StreamingAsrHandle private constructor(
    private val source: String,
) : MlHandle(MlNative::destroyZipformer) {
    interface Listener {
        fun onPartial(text: String)

        fun onFinal(text: String)
    }

    var listener: Listener? = null

    /**
     * Step the streaming Zipformer encoder over one `[CHUNK_FRAMES, FEATURE_DIM]` (39 x 80) fbank
     * chunk and return emitted token ids, or null when unavailable or on wrong input size/failure.
     *
     * Returns an empty array until Stage D's transducer decoder/joiner search is wired natively.
     */
    fun transcribeChunk(fbank: FloatArray): IntArray? {
        if (handle == 0L) return null
        if (fbank.size != CHUNK_FRAMES * FEATURE_DIM) return null
        return MlNative.transcribeZipformer(handle, fbank)
    }

    /**
     * Incremental 16 kHz mono PCM entry point for Rewind's chunk loop.
     *
     * Front-end PCM-to-fbank framing and Stage D token-to-text emission wire here once the
     * transducer decoder lands; until then this is a safe no-op.
     */
    fun acceptChunk(pcm: FloatArray) {
        if (handle == 0L || pcm.isEmpty()) return
    }

    fun finishUtterance() {
        listener?.onFinal("")
    }

    override fun toString(): String = "zipformer-en-20M from $source"

    companion object {
        private const val TAG = "StreamingAsrHandle"

        /** Audio sample rate expected by the Zipformer front end (16 kHz mono). */
        const val SAMPLE_RATE = 16_000

        /** Log-mel fbank feature dimension per frame. */
        const val FEATURE_DIM = 80

        /** Streaming fbank frames per encoder chunk (`[1, 39, 80]`). */
        const val CHUNK_FRAMES = 39

        /** Default asset directory holding the three `.maml` graphs. */
        const val ASSET_DIR = "rewind-models"

        /** Encoder `.maml` filename (graph id 28). */
        const val ENCODER_GRAPH = "zipformer_encoder.maml"

        /** Decoder `.maml` filename (graph id 29). */
        const val DECODER_GRAPH = "zipformer_decoder.maml"

        /** Joiner `.maml` filename (graph id 30). */
        const val JOINER_GRAPH = "zipformer_joiner.maml"

        /** Inert unavailable handle (no assets loaded). */
        fun create(): StreamingAsrHandle = StreamingAsrHandle("none")

        /**
         * Open `zipformer_encoder.maml`, `zipformer_decoder.maml`, and `zipformer_joiner.maml`
         * from [assets] under [dir] and bring up the native streaming Zipformer handle.
         *
         * Returns an unavailable handle (`isAvailable == false`) if any asset is missing,
         * compressed, malformed, or if Vulkan fp16 compute is unavailable.
         */
        fun inAssets(
            assets: AssetManager,
            dir: String = ASSET_DIR,
        ): StreamingAsrHandle {
            val instance = StreamingAsrHandle("the APK's $dir/")
            instance.handle = load(TAG, "$dir/") { openFromAssets(assets, dir) }
            return instance
        }

        private fun openFromAssets(
            assets: AssetManager,
            dir: String,
        ): Long {
            val paths =
                listOf(
                    "$dir/$ENCODER_GRAPH",
                    "$dir/$DECODER_GRAPH",
                    "$dir/$JOINER_GRAPH",
                )
            val fds = IntArray(paths.size) { -1 }
            val offsets = LongArray(paths.size)
            val lengths = LongArray(paths.size)
            var handed = false
            try {
                for (i in paths.indices) {
                    assets.openFd(paths[i]).use { afd ->
                        offsets[i] = afd.startOffset
                        lengths[i] = afd.length
                        fds[i] = afd.parcelFileDescriptor.detachFd()
                    }
                }
                val created =
                    MlNative.createZipformer(
                        fds[0],
                        offsets[0],
                        lengths[0],
                        fds[1],
                        offsets[1],
                        lengths[1],
                        fds[2],
                        offsets[2],
                        lengths[2],
                    )
                handed = true
                return created
            } finally {
                if (!handed) {
                    fds.forEach { if (it >= 0) closeFd(it) }
                }
            }
        }
    }
}
