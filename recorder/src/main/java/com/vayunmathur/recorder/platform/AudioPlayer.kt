package com.vayunmathur.recorder.platform

import android.media.MediaPlayer
import java.io.File

/**
 * The one owner of [MediaPlayer] for playback of a single recording file.
 * Position polling stays with the caller; this class owns prepare/play/
 * pause/seek/release and forwards natural completion.
 */
class AudioPlayer(
    private val onCompletion: () -> Unit,
) {
    private var player: MediaPlayer? = null

    /** True while audio is playing (false when paused, stopped, or unprepared). */
    val isPlaying: Boolean get() = player?.isPlaying == true

    /** Current playback position in millis, or 0 when nothing is prepared. */
    val positionMs: Int get() = player?.currentPosition ?: 0

    /** Total duration of the prepared file in millis, or 0 when unprepared. */
    val durationMs: Int get() = player?.duration?.coerceAtLeast(0) ?: 0

    /** Prepares [file] for playback; false when the file cannot be played. */
    fun prepare(file: File): Boolean {
        release()
        return try {
            player =
                MediaPlayer().apply {
                    setDataSource(file.absolutePath)
                    setOnCompletionListener { onCompletion() }
                    prepare()
                }
            true
        } catch (expected: Exception) {
            player = null
            false
        }
    }

    /** Starts or resumes playback; returns false when nothing is prepared or start fails. */
    fun play(): Boolean {
        val active = player ?: return false
        return runCatching {
            active.start()
            true
        }.getOrDefault(false)
    }

    fun pause() {
        runCatching { if (player?.isPlaying == true) player?.pause() }
    }

    /** Seeks within the prepared file, clamped by MediaPlayer itself. */
    fun seekTo(positionMs: Int) {
        runCatching { player?.seekTo(positionMs.coerceAtLeast(0)) }
    }

    /** Stops playback and releases the player; safe to call repeatedly. */
    fun release() {
        player?.let { active ->
            runCatching { if (active.isPlaying) active.stop() }
            runCatching { active.release() }
        }
        player = null
    }
}
