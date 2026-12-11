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
 * ([com.vayunmathur.translate.domain.translateInChunks]) under [lock]:
 * the native decoder caps one call's output and returns hitting the cap as a
 * successful partial translation, so a whole paragraph in one call silently
 * loses its tail.
 *
 * [stateLock] coordinates [close] (called non-suspending from `ViewModel.onCleared`)
 * against in-flight native calls without blocking the main thread: if [close] arrives
 * while native inference is running, disposal is deferred until that call exits.
 */
class NllbTranslator(
    private val context: Context,
) : TranslationEngine {
    private val lock = Mutex()
    private val stateLock = Any()
    private var model: NllbHandle? = null
    private var attempts = 0
    private var inFlight = false
    private var closed = false

    override suspend fun isAvailable(): Boolean =
        withContext(Dispatchers.Default) {
            lock.withLock { ensure() != null }
        }

    override suspend fun detectLanguage(text: String): String? = detectLanguageCode(text)

    // Broad catch is deliberate: the native translator throws undocumented
    // RuntimeExceptions on bad input, which read as "untranslatable".
    @Suppress("TooGenericExceptionCaught")
    override suspend fun translate(
        text: String,
        from: String?,
        to: String,
    ): String? =
        withContext(Dispatchers.Default) {
            if (text.isBlank()) return@withContext ""
            // Auto means detect first; the English token is only the fallback.
            val requested = from?.takeIf { it.isNotBlank() && it != Languages.AUTO.code }
            val sourceCode = requested ?: detectLanguageCode(text) ?: AUTO_FALLBACK
            val source =
                NllbModel.tokenId(Languages.byCode(sourceCode).flores)
                    ?: return@withContext null
            val target =
                NllbModel.tokenId(Languages.byCode(to).flores)
                    ?: return@withContext null
            lock.withLock {
                val handle = acquireHandleForInference() ?: return@withContext null
                try {
                    // Chunked, per the handle's contract: one call per
                    // sentence-sized piece (see domain/TranslationChunks).
                    translateInChunks(text) { chunk ->
                        handle.translate(chunk, source, target)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.error(TAG, "translate failed", e)
                    null
                } finally {
                    releaseAfterInference()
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
     * Non-blocking so `ViewModel.onCleared` never blocks the main thread: if a native
     * translation is currently executing, the handle is closed as soon as that call
     * returns in [releaseAfterInference].
     */
    fun close() {
        val toClose =
            synchronized(stateLock) {
                closed = true
                if (!inFlight) model.also { model = null } else null
            }
        toClose?.close()
    }

    private fun acquireHandleForInference(): NllbHandle? {
        val handle = ensure() ?: return null
        return synchronized(stateLock) {
            if (closed || model !== handle) {
                null
            } else {
                inFlight = true
                handle
            }
        }
    }

    private fun releaseAfterInference() {
        val toClose =
            synchronized(stateLock) {
                inFlight = false
                if (closed) model.also { model = null } else null
            }
        toClose?.close()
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
        synchronized(stateLock) {
            model?.let { return it }
            if (closed) return null
        }
        if (attempts >= MAX_ATTEMPTS || !NllbModel.isDownloaded(context)) return null
        attempts++
        val reclaimed = NllbModel.deleteRetired(context)
        if (reclaimed > 0) {
            Log.status(TAG, "reclaimed $reclaimed bytes of retired SMaLL-100 weights")
        }
        val handle = openHandle() ?: return null
        return installHandle(handle)
    }

    private fun installHandle(handle: NllbHandle): NllbHandle? {
        if (!handle.isAvailable) {
            handle.close()
            return null
        }
        val installed =
            synchronized(stateLock) {
                if (closed) {
                    false
                } else {
                    model = handle
                    true
                }
            }
        if (!installed) {
            handle.close()
            return null
        }
        return handle
    }

    // Native/session init can fail with either LinkageError or an undocumented RuntimeException.
    @Suppress("TooGenericExceptionCaught")
    private fun openHandle(): NllbHandle? =
        try {
            NllbHandle.inDirectory(NllbModel.modelDir(context))
        } catch (e: LinkageError) {
            Log.error(TAG, "cannot load the NLLB native library", e)
            null
        } catch (e: Exception) {
            Log.error(TAG, "cannot load the NLLB model", e)
            null
        }

    /** Logging, Auto fallback, and load-retry constants for [NllbTranslator]. */
    companion object {
        private const val TAG = "NllbTranslator"

        /**
         * The source used when the UI's source is Auto and [detectLanguageCode]
         * found no evidence it trusts. English mirrors [Languages.AUTO].
         */
        private const val AUTO_FALLBACK = "en"

        /** One retry, for a download that completed between two calls. See `ensure`. */
        private const val MAX_ATTEMPTS = 2
    }
}
