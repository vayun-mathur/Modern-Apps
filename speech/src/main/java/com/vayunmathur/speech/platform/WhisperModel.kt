package com.vayunmathur.speech.platform

import android.content.Context
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException

/**
 * Asset location of the offline **whisper-base** (multilingual, ~99 languages) recogniser.
 *
 * One 70.6 MiB `whisper_base.maml` ships in assets and is read by [WhisperEngine] through
 * `:library:ml`.
 */
object WhisperModel {
    private const val TAG = "WhisperModel"

    const val DIR = "whisper-base"

    /** The graph, relative to [DIR]. `generation_config.json` and `vocab.json` sit beside it. */
    const val GRAPH = "whisper_base.maml"

    /**
     * True if the bundled model is readable. Barring a corrupt install this is always true; it
     * exists so the setup screen can report a broken build rather than silently failing to
     * transcribe.
     */
    @Suppress("TooGenericExceptionCaught")
    fun isReady(context: Context): Boolean =
        try {
            context.assets.list(DIR)?.contains(GRAPH) == true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error(TAG, "cannot list Whisper assets", e)
            false
        }
}
