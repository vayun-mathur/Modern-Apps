package com.vayunmathur.education.platform

import android.content.Context
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.log.Log
import java.util.Locale

/**
 * Thin wrapper over Android [TextToSpeech] for the audio-first K-2 shell:
 * prompts and labels are narrated (tap-to-hear). Init is async; calls before
 * the engine is ready are no-ops.
 *
 * [narrate] prefers a bundled narration clip (`assets/audio/<audioRef>`) when
 * one is provided and present, falling back to TTS of the text otherwise — so
 * content authors can drop in recorded audio without any code change.
 */
class Narrator(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val playerLock = Any()

    @Volatile
    private var ready = false

    @Volatile
    private var shutDown = false

    private var player: MediaPlayer? = null
    private val tts: TextToSpeech =
        TextToSpeech(appContext) { status ->
            if (shutDown) return@TextToSpeech
            if (status == TextToSpeech.SUCCESS) {
                runCatching { tts.language = Locale.getDefault() }
                    .onSuccess { ready = true }
                    .onFailure { Log.status(TAG, "could not set TTS language", it) }
            }
        }

    /** Narrate [text], preferring a bundled clip at `assets/audio/<audioRef>`. */
    fun narrate(
        text: String,
        audioRef: String? = null,
    ) {
        if (shutDown) return
        stop()
        if (audioRef != null && playAsset("audio/$audioRef")) return
        speak(text)
    }

    fun speak(text: String) {
        if (shutDown || !ready || text.isBlank()) return
        runCatching {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, text.hashCode().toString())
        }.onFailure { Log.status(TAG, "TTS speak failed", it) }
    }

    // Broad catch is deliberate: asset reads and MediaPlayer setup throw undocumented
    // RuntimeExceptions (not just IOException), which read as "no bundled clip".
    @Suppress("TooGenericExceptionCaught")
    private fun playAsset(path: String): Boolean {
        var mp: MediaPlayer? = null
        return try {
            appContext.assets.openFd(path).use { afd ->
                val created = MediaPlayer()
                mp = created
                created.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                created.setOnCompletionListener { finished ->
                    synchronized(playerLock) {
                        if (player === finished) player = null
                    }
                    runCatching { finished.release() }
                }
                created.prepare()
                created.start()
                val previous =
                    synchronized(playerLock) {
                        val prev = player
                        player = created
                        prev
                    }
                if (previous != null) {
                    runCatching { previous.stop() }
                    runCatching { previous.release() }
                }
            }
            true
        } catch (e: Exception) {
            val active = synchronized(playerLock) { player }
            if (mp != null && active !== mp) runCatching { mp.release() }
            Log.status(TAG, "could not play bundled clip $path", e)
            false
        }
    }

    fun stop() {
        if (ready && !shutDown) {
            runCatching { tts.stop() }
                .onFailure { Log.status(TAG, "TTS stop failed", it) }
        }
        val current =
            synchronized(playerLock) {
                val prev = player
                player = null
                prev
            }
        if (current != null) {
            runCatching { current.stop() }
            runCatching { current.release() }
        }
    }

    fun shutdown() {
        shutDown = true
        ready = false
        stop()
        runCatching { tts.shutdown() }
            .onFailure { Log.status(TAG, "TTS shutdown failed", it) }
    }

    private companion object {
        const val TAG = "Narrator"
    }
}

val LocalNarrator = staticCompositionLocalOf<Narrator?> { null }

/** Creates a [Narrator] scoped to the composition, shutting it down on dispose. */
@Composable
fun rememberNarrator(): Narrator {
    val context = LocalContext.current
    val narrator = remember { Narrator(context) }
    DisposableEffect(Unit) {
        onDispose { narrator.shutdown() }
    }
    return narrator
}
