package com.vayunmathur.library.ml

import android.content.res.AssetManager
import com.vayunmathur.library.log.Log

/**
 * On-device streaming English ASR for Rewind: sherpa-onnx Zipformer en-20M INT8 on the Vulkan
 * compute runtime with Stage-D host-CPU Kaldi fbank, transducer decoder/joiner, greedy search, and
 * SentencePiece [TokenTable] text decoding.
 *
 * Loads `zipformer_encoder.maml`, `zipformer_decoder.maml`, `zipformer_joiner.maml`, and
 * `tokens.txt` from APK assets via [inAssets], streaming `.maml` weights from uncompressed
 * `AssetFileDescriptor`s (`noCompress += "maml"` in the hosting app). Construction never throws:
 * missing/compressed assets, an absent native library, or a device without Vulkan fp16 compute
 * leave [isAvailable] false and [transcribeChunk] returning null.
 *
 * Thread-safe against concurrent [close]: native steps and [close] serialise on an internal lock,
 * and [listener] callbacks are invoked outside that lock.
 */
class StreamingAsrHandle private constructor(
    private val source: String,
    private val tokenTable: TokenTable?,
) : MlHandle(MlNative::destroyZipformer) {
    interface Listener {
        fun onPartial(text: String)

        fun onFinal(text: String)
    }

    @Volatile
    var listener: Listener? = null

    private val callLock = Any()
    private val utteranceTokens = ArrayList<Int>()

    /**
     * Step the streaming Zipformer encoder + Stage-D greedy transducer search over one
     * `[CHUNK_FRAMES, FEATURE_DIM]` (39 x 80 = 3120 floats) fbank chunk and return newly emitted
     * non-blank token IDs, or null when unavailable or on wrong input size/failure.
     */
    fun transcribeChunk(fbank: FloatArray): IntArray? =
        synchronized(callLock) {
            if (handle == 0L || fbank.size != CHUNK_FLOATS) {
                null
            } else {
                MlNative.transcribeZipformer(handle, fbank)
            }
        }

    /**
     * Feed 16 kHz mono float32 PCM (`[-1, 1]`) into the streaming Kaldi fbank extractor. Whenever
     * one or more 39-frame (3120-float) chunks complete on the 32-frame hop, native runs the
     * encoder and greedy search, appends any emitted non-blank token IDs to the current utterance,
     * and notifies [listener] with the updated decoded text via [Listener.onPartial].
     */
    fun acceptChunk(pcm: FloatArray) {
        if (pcm.isEmpty()) return
        val partial =
            synchronized(callLock) {
                if (handle == 0L) return
                val emitted = MlNative.acceptZipformerPcm(handle, pcm) ?: return
                if (emitted.isEmpty()) return
                appendEmitted(emitted)
                decodeCurrentUtterance()
            }
        if (partial.isNotEmpty()) {
            listener?.onPartial(partial)
        }
    }

    /**
     * Flush trailing frames at end-of-utterance (0.66 s zero tail pad + remaining 39-frame
     * chunks), reset native fbank/encoder/decoder state for the next utterance, and deliver the
     * complete decoded text to [listener] via [Listener.onFinal].
     */
    fun finishUtterance() {
        val finalText =
            synchronized(callLock) {
                if (handle != 0L) {
                    val tail = MlNative.finishZipformer(handle)
                    if (tail != null && tail.isNotEmpty()) {
                        appendEmitted(tail)
                    }
                }
                val text = decodeCurrentUtterance()
                utteranceTokens.clear()
                text
            }
        listener?.onFinal(finalText)
    }

    /** Decode raw emitted token IDs with this handle's [TokenTable] (empty when unavailable). */
    fun decodeTokens(ids: IntArray): String = tokenTable?.decodeIds(ids).orEmpty()

    override fun close() {
        synchronized(callLock) {
            utteranceTokens.clear()
            super.close()
        }
    }

    private fun appendEmitted(ids: IntArray) {
        for (id in ids) {
            if (id != TokenTable.BLANK_ID) {
                utteranceTokens.add(id)
            }
        }
    }

    private fun decodeCurrentUtterance(): String = tokenTable?.decodeIds(utteranceTokens).orEmpty()

    override fun toString(): String = "zipformer-en-20M from $source"

    companion object {
        private const val TAG = "StreamingAsrHandle"

        /** Audio sample rate expected by the Zipformer front end (16 kHz mono). */
        const val SAMPLE_RATE = 16_000

        /** Log-mel fbank feature dimension per frame. */
        const val FEATURE_DIM = 80

        /** Streaming fbank frames per encoder chunk (`[1, 39, 80]`). */
        const val CHUNK_FRAMES = 39

        /** Fbank frame hop between consecutive streaming encoder chunks. */
        const val CHUNK_HOP = 32

        /** Float count per `[CHUNK_FRAMES, FEATURE_DIM]` encoder chunk (3120). */
        const val CHUNK_FLOATS = CHUNK_FRAMES * FEATURE_DIM

        /** Default asset directory holding the three `.maml` graphs and `tokens.txt`. */
        const val ASSET_DIR = "rewind-models"

        /** Encoder `.maml` filename (graph id 28). */
        const val ENCODER_GRAPH = "zipformer_encoder.maml"

        /** Decoder `.maml` filename (graph id 29). */
        const val DECODER_GRAPH = "zipformer_decoder.maml"

        /** Joiner `.maml` filename (graph id 30). */
        const val JOINER_GRAPH = "zipformer_joiner.maml"

        /** SentencePiece token table filename. */
        const val TOKENS_FILE = "tokens.txt"

        /** Inert unavailable handle (no assets loaded). */
        fun create(): StreamingAsrHandle = StreamingAsrHandle("none", null)

        /**
         * Open `tokens.txt`, `zipformer_encoder.maml`, `zipformer_decoder.maml`, and
         * `zipformer_joiner.maml` from [assets] under [dir] and bring up the native streaming
         * Zipformer handle.
         *
         * Returns an unavailable handle (`isAvailable == false`) if any asset is missing,
         * compressed, malformed, or if Vulkan fp16 compute is unavailable.
         */
        fun inAssets(
            assets: AssetManager,
            dir: String = ASSET_DIR,
        ): StreamingAsrHandle {
            val tokens = loadTokens(assets, "$dir/$TOKENS_FILE")
            val instance = StreamingAsrHandle("the APK's $dir/", tokens)
            if (tokens != null) {
                instance.handle = load(TAG, "$dir/") { openFromAssets(assets, dir) }
            }
            return instance
        }

        private fun loadTokens(
            assets: AssetManager,
            path: String,
        ): TokenTable? =
            try {
                val text = assets.open(path).bufferedReader().use { it.readText() }
                val parsed = TokenTable.parse(text)
                if (parsed == null) {
                    Log.error(TAG, "malformed token table at $path")
                }
                parsed
            } catch (expected: Exception) {
                Log.error(TAG, "cannot open $path", expected)
                null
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
