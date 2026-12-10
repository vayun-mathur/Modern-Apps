package com.vayunmathur.translate.platform

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ml.NllbHandle
import com.vayunmathur.translate.domain.Languages
import com.vayunmathur.translate.domain.TranslationEngine
import com.vayunmathur.translate.domain.detectLanguageCode
import com.vayunmathur.translate.domain.translateInChunks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * [TranslationEngine] backed by [NllbHandle] - NLLB-200-distilled-600M on `:library:ml`'s
 * Vulkan runtime.
 *
 * The model is loaded lazily from [NllbModel.modelDir] the first time it is needed, and only
 * if the two files have been downloaded; until then [isAvailable] is false and the UI shows
 * a download prompt.
 *
 * NLLB needs BOTH the source and the target language: the source token leads the encoder
 * input and the target token forced-BOSes the decoder. Native cannot detect the source
 * language, so a null [from] (the UI's Auto sentinel) is detected here by
 * [detectLanguageCode] — a French text under Auto gets the French source token, not the
 * English one. Only when the detector finds no evidence it trusts does the
 * [AUTO_FALLBACK] source apply: English, because it is the highest-resource
 * training pair and the least surprising fallback.
 *
 * Long input is translated in sentence-sized chunks
 * ([com.vayunmathur.translate.domain.translateInChunks]) under the same lock:
 * the native decoder caps one call's output and returns hitting the cap as a
 * successful partial translation, so a whole paragraph in one call silently
 * loses its tail.
 *
 * # The lock is not only for the handle
 *
 * A translation keeps its KV caches on the device and re-records the network on the way in,
 * so two concurrent calls would clobber each other's state. The mutex therefore covers the
 * whole of [translate] rather than just the load, and [close] too.
 */
class NllbTranslator(private val context: Context) : TranslationEngine {

    private val lock = Mutex()
    private var model: NllbHandle? = null
    private var attempts = 0
    @Volatile
    private var closed = false

    override suspend fun isAvailable(): Boolean = withContext(Dispatchers.Default) {
        lock.withLock { ensure() != null }
    }

    override suspend fun detectLanguage(text: String): String? = detectLanguageCode(text)

    // Broad catch is deliberate: the native translator throws undocumented
    // RuntimeExceptions on bad input, which read as "untranslatable".
    @Suppress("TooGenericExceptionCaught")
    override suspend fun translate(text: String, from: String?, to: String): String? =
        withContext(Dispatchers.Default) {
            if (text.isBlank()) return@withContext ""
            // Auto means detect first; the English token is only the fallback.
            val requested = from?.takeIf { it.isNotBlank() && it != Languages.AUTO.code }
            val sourceCode = requested ?: detectLanguageCode(text) ?: AUTO_FALLBACK
            val source = NllbModel.tokenId(Languages.byCode(sourceCode).flores)
                ?: return@withContext null
            val target = NllbModel.tokenId(Languages.byCode(to).flores)
                ?: return@withContext null
            lock.withLock {
                val handle = ensure() ?: return@withContext null
                try {
                    // Chunked, per the handle's contract: one call per
                    // sentence-sized piece (see domain/TranslationChunks).
                    // A single whole-text call is silently capped by the
                    // native decoder and loses everything past the cap.
                    translateInChunks(text) { chunk ->
                        handle.translate(chunk, source, target)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.error(TAG, "translate failed", e)
                    null
                }
            }
        }

    /**
     * Call after a successful model download so the next use loads it. Also
     * the explicit-retry escape from the [MAX_ATTEMPTS] latch in [ensure]:
     * without a reset, two failed session creations would make every later
     * load attempt a no-op and a user retry could never succeed.
     */
    suspend fun reset() = lock.withLock { attempts = 0 }

    /**
     * Free the model. Terminal: nothing loads again afterwards, and it is idempotent.
     *
     * Deliberately **not** `suspend`, because the only caller is `ViewModel.onCleared`,
     * which is not. That means it does not take [lock], so it must not run while a
     * translation is in flight - which `onCleared` guarantees: `viewModelScope` is
     * cancelled before it runs and the UI cannot ask for another translation once the
     * view model is cleared.
     */
    fun close() {
        closed = true
        model?.close()
        model = null
    }

    /**
     * The loaded model, loading it if the files are present.
     *
     * Retries are capped at [MAX_ATTEMPTS] rather than latched on the first failure,
     * because the one recoverable cause - a download that finished between two calls -
     * is exactly the case a latch would make permanent. Anything else fails twice and
     * stays failed.
     */
    private fun ensure(): NllbHandle? {
        model?.let { return it }
        if (closed || attempts >= MAX_ATTEMPTS) return null
        if (!NllbModel.isDownloaded(context)) return null
        attempts++
        val reclaimed = NllbModel.deleteRetired(context)
        if (reclaimed > 0) {
            Log.status(TAG, "reclaimed $reclaimed bytes of retired SMaLL-100 weights")
        }
        // inDirectory is documented never to throw, but a load failure must
        // read as "unavailable" here, not propagate and leave a caller in a
        // permanent loading state; TranslatorLoader also guards this.
        val handle = try {
            NllbHandle.inDirectory(NllbModel.modelDir(context))
        } catch (e: Throwable) {
            // Native/session failures can surface as linkage Errors, not
            // Exceptions; any of them means "unavailable", not a crash.
            Log.error(TAG, "cannot load the NLLB model", e)
            return null
        }
        if (!handle.isAvailable) {
            handle.close()
            return null
        }
        model = handle
        return handle
    }

    /** Logging, Auto fallback, and load-retry constants for [NllbTranslator]. */
    companion object {
        private const val TAG = "NllbTranslator"

        /**
         * The source used when the UI's source is Auto and [detectLanguageCode]
         * found no evidence it trusts. English, because it is the
         * highest-resource training pair and the least surprising fallback - and
         * because [com.vayunmathur.translate.domain.Languages.AUTO] mirrors it, so the
         * two cannot drift apart without the compiler noticing only one changed.
         */
        private const val AUTO_FALLBACK = "en"

        /** One retry, for a download that completed between two calls. See `ensure`. */
        private const val MAX_ATTEMPTS = 2
    }
}

