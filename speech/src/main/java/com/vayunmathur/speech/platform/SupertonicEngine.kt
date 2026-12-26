package com.vayunmathur.speech.platform

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ml.SupertonicSynthesizer
import com.vayunmathur.speech.domain.SupertonicVoices
import kotlinx.coroutines.CancellationException
import java.io.File
import java.text.BreakIterator
import java.util.Locale

/**
 * The one Supertonic handle the TTS service speaks through.
 *
 * Supertonic has one set of networks for all 31 languages, and a voice is two small style tensors,
 * so there is one handle for the life of the service and switching voices uploads nothing.
 *
 * # Threading
 *
 * [SupertonicSynthesizer] is not thread-safe, so every call here is synchronised on [lock].
 * `TextToSpeechService` serialises `onSynthesizeText` itself, while [preload] runs on a background
 * thread from `onCreate` and [close] arrives from `onDestroy`.
 */
open class SupertonicEngine(
    private val context: Context,
) {
    private val lock = Any()
    private var synthesizer: SupertonicSynthesizer? = null
    private var voice: String = SupertonicVoices.DEFAULT_VOICE
    private var attempts = 0

    @Volatile
    private var closed = false

    /** Supertonic's output rate, fixed by the vocoder rather than by the voice. */
    val sampleRate: Int get() = SupertonicSynthesizer.SAMPLE_RATE

    /** Bring the four networks up, returning whether they came up. Idempotent after first load. */
    open fun preload(): Boolean = synchronized(lock) { ensure() != null }

    /**
     * Switch to `style`, returning whether it took. An unknown style is refused rather than
     * silently falling back.
     */
    open fun voice(style: String): Boolean =
        synchronized(lock) {
            if (style !in SupertonicVoices.VOICES) return false
            val engine = ensure() ?: return false
            if (style == voice) return true
            if (!engine.voice(style)) return false
            voice = style
            true
        }

    /**
     * Synthesise `text` and hand the samples to `onChunk` in pieces, stopping early if it returns
     * false.
     *
     * Text is split into sentences (`BreakIterator`) and overly long runs are further bounded by
     * [MAX_SENTENCE_CHARS] so a single GPU synthesis pass stays bounded in memory. [lock] covers
     * synthesis and not audio delivery.
     */
    open fun synthesize(
        text: String,
        language: String,
        onChunk: (FloatArray) -> Boolean,
    ): Boolean {
        var spoke = false
        for (sentence in sentences(text, language)) {
            if (closed) return false
            val samples =
                synchronized(lock) {
                    val engine = ensure() ?: return false
                    // Broad catch is deliberate: the native synthesizer throws undocumented
                    // RuntimeExceptions (not just IllegalStateException) on bad input.
                    @Suppress("TooGenericExceptionCaught")
                    try {
                        engine.synthesize(sentence, language)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.error(TAG, "synthesis failed", e)
                        return false
                    }
                }
            var offset = 0
            while (offset < samples.size) {
                val n = minOf(CHUNK_SAMPLES, samples.size - offset)
                if (!onChunk(samples.copyOfRange(offset, offset + n))) return false
                offset += n
            }
            spoke = spoke || samples.isNotEmpty()
        }
        return spoke
    }

    /** `text` as trimmed, non-blank, length-bounded sentences in `language`'s rules. */
    internal fun sentences(
        text: String,
        language: String,
    ): List<String> {
        val breaks = BreakIterator.getSentenceInstance(Locale.forLanguageTag(language))
        breaks.setText(text)
        val out = mutableListOf<String>()
        var start = breaks.first()
        var end = breaks.next()
        while (end != BreakIterator.DONE) {
            val trimmed = text.substring(start, end).trim()
            if (trimmed.isNotEmpty()) {
                splitLongSentence(trimmed, out)
            }
            start = end
            end = breaks.next()
        }
        return out
    }

    private fun splitLongSentence(
        sentence: String,
        out: MutableList<String>,
    ) {
        if (sentence.length <= MAX_SENTENCE_CHARS) {
            out.add(sentence)
            return
        }
        var offset = 0
        while (offset < sentence.length) {
            val limit = minOf(offset + MAX_SENTENCE_CHARS, sentence.length)
            val splitAt =
                if (limit == sentence.length) {
                    limit
                } else {
                    val space = sentence.lastIndexOf(' ', limit)
                    if (space > offset) space else limit
                }
            sentence
                .substring(offset, splitAt)
                .trim()
                .takeIf { it.isNotEmpty() }
                ?.let(out::add)
            offset = if (splitAt < sentence.length && sentence[splitAt] == ' ') splitAt + 1 else splitAt
        }
    }

    /**
     * Marks this engine closed without blocking on [lock], so an in-flight synthesis stops between
     * sentences and a racing [preload] refuses to allocate new native state while teardown waits
     * off the main thread.
     */
    open fun markClosed() {
        closed = true
    }

    /**
     * Free the four networks. Idempotent, and **terminal**.
     *
     * Marks [closed] before acquiring [lock] so an in-flight synthesis stops between sentences and
     * a racing [preload] cannot rebuild GPU state after teardown.
     */
    open fun close() {
        closed = true
        synchronized(lock) {
            synthesizer?.close()
            synthesizer = null
        }
    }

    private fun ensure(): SupertonicSynthesizer? {
        synthesizer?.let { return it }
        if (closed || attempts >= MAX_ATTEMPTS) return null
        attempts++
        val built = SupertonicSynthesizer.inAssets(context.assets, voice = voice)
        if (!built.isAvailable) {
            Log.error(TAG, "the Supertonic bundle is not usable on this device (attempt $attempts)")
            built.close()
            return null
        }
        synthesizer = built
        return built
    }

    private companion object {
        const val TAG = "SupertonicEngine"

        /** Loads to try before giving up for the life of the process. See [ensure]. */
        const val MAX_ATTEMPTS = 2

        /** Samples per chunk handed to the callback (93 ms at 44.1 kHz). */
        const val CHUNK_SAMPLES = 4096

        /** Upper bound per sentence pass so punctuation-free inputs cannot blow up GPU memory. */
        const val MAX_SENTENCE_CHARS = 400
    }
}

/**
 * Whether the Supertonic bundle is in the APK, without bringing up a GPU or reading a weight.
 *
 * Cheap: `AssetManager.list` on one directory, no asset opened. Cached for successful checks only.
 */
object SupertonicBundle {
    @Volatile
    private var present: Boolean? = null

    fun isPresent(context: Context): Boolean {
        present?.let { return it }
        // Broad catch is deliberate: AssetManager throws undocumented RuntimeExceptions
        // (not just IOException) on corrupt installs.
        @Suppress("TooGenericExceptionCaught")
        val entries =
            try {
                context.assets
                    .list(SupertonicSynthesizer.ASSET_PATH)
                    ?.toSet()
                    .orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "cannot list the Supertonic assets", e)
                return false
            }
        val found = REQUIRED.all { it in entries }
        present = found
        return found
    }

    /**
     * Delete any orphaned `piper/` tree under `getExternalFilesDir` on upgraded installs.
     * Best effort; runs off the main thread from the TTS service's `onCreate`.
     */
    fun deleteOrphanedPiperVoices(context: Context) {
        val root = File(context.getExternalFilesDir(null), "piper")
        if (!root.isDirectory) return
        val freed =
            runCatching {
                val bytes = root.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
                root.deleteRecursively()
                bytes
            }.onFailure { e ->
                Log.status(TAG, "failed to remove orphaned Piper voices", e)
            }.getOrNull() ?: return
        Log.status(TAG, "removed ${freed / BYTES_PER_MB} MB of Piper voices that nothing reads")
    }

    private const val TAG = "SupertonicBundle"

    /** Bytes in a megabyte, for logging reclaimed voice data. */
    private const val BYTES_PER_MB = 1024 * 1024

    /** The four plans, the codepoint table and the default voice. */
    private val REQUIRED =
        listOf(
            "supertonic_dp.maml",
            "supertonic_ttl.maml",
            "supertonic_ve.maml",
            "supertonic_voc.maml",
            "unicode_indexer.bin",
            SupertonicSynthesizer.styleName(SupertonicVoices.DEFAULT_VOICE),
        )
}
