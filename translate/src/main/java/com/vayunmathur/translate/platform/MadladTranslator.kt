package com.vayunmathur.translate.platform

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ml.MadladHandle
import com.vayunmathur.translate.domain.TranslationEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * [TranslationEngine] backed by [MadladHandle] — MADLAD400-3B-MT on `:library:ml`'s
 * Vulkan runtime.
 *
 * The model is loaded lazily from [MadladModel.modelDir] the first time it is needed, and only
 * if the two files have been downloaded; until then [isAvailable] is false and the UI shows
 * a download prompt. Language detection is unnecessary — the UI's source picker names the
 * source — so [detectLanguage] returns null.
 *
 * MADLAD needs only the TARGET language: its tag (`<2en>`) leads the encoder source and
 * the decoder starts unforced from `<unk>`. [stateLock] serializes [close] against
 * in-flight native calls without blocking the main thread.
 */
class MadladTranslator(
    private val context: Context,
) : TranslationEngine {
    private val lock = Mutex()
    private val stateLock = Any()
    private var model: MadladHandle? = null
    private var attempts = 0
    private var inFlight = false
    private var closed = false

    override suspend fun isAvailable(): Boolean =
        withContext(Dispatchers.Default) {
            lock.withLock { ensure() != null }
        }

    override suspend fun detectLanguage(text: String): String? = null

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
            val tag =
                MadladModel.targetTag(to)
                    ?: return@withContext null
            lock.withLock {
                val handle = acquireHandleForInference() ?: return@withContext null
                try {
                    handle.translate(text, tag)?.ifBlank { null }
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

    /** Call after a successful model download so the next use loads it. */
    suspend fun reset() = lock.withLock { attempts = 0 }

    /**
     * Free the model. Terminal: nothing loads again afterwards, and it is idempotent.
     * Non-blocking: defers handle disposal if native inference is in flight.
     */
    fun close() {
        val toClose =
            synchronized(stateLock) {
                closed = true
                if (!inFlight) model.also { model = null } else null
            }
        toClose?.close()
    }

    private fun acquireHandleForInference(): MadladHandle? {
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

    private fun ensure(): MadladHandle? {
        synchronized(stateLock) {
            model?.let { return it }
            if (closed) return null
        }
        if (attempts >= MAX_ATTEMPTS || !MadladModel.isDownloaded(context)) return null
        attempts++
        val handle = openHandle() ?: return null
        return installHandle(handle)
    }

    private fun installHandle(handle: MadladHandle): MadladHandle? {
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

    @Suppress("TooGenericExceptionCaught")
    private fun openHandle(): MadladHandle? =
        try {
            MadladHandle.inDirectory(MadladModel.modelDir(context))
        } catch (e: LinkageError) {
            Log.error(TAG, "cannot load the MADLAD native library", e)
            null
        } catch (e: Exception) {
            Log.error(TAG, "cannot load the MADLAD model", e)
            null
        }

    /** Logging and load-retry constants for [MadladTranslator]. */
    companion object {
        private const val TAG = "MadladTranslator"

        /** One retry, for a download that completed between two calls. See `ensure`. */
        private const val MAX_ATTEMPTS = 2
    }
}
