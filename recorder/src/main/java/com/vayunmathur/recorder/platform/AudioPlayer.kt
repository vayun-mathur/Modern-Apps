package com.vayunmathur.recorder.platform

import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import com.vayunmathur.library.log.Log
import java.io.File
import java.io.IOException

/**
 * The one owner of [MediaPlayer] for playback of a single recording file.
 * Position polling stays with the caller; this class owns thread-safe
 * prepare/play/pause/seek/release and forwards completion and async errors
 * on the main thread.
 */
class AudioPlayer(
    private val onCompletion: () -> Unit,
    private val onError: () -> Unit = {},
) {
    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var generation: Long = 0L

    /** True while audio is playing (false when paused, stopped, or unprepared). */
    val isPlaying: Boolean
        get() =
            synchronized(lock) {
                try {
                    player?.isPlaying == true
                } catch (expected: IllegalStateException) {
                    Log.debug(TAG, "MediaPlayer.isPlaying threw IllegalStateException", expected)
                    false
                }
            }

    /** Current playback position in millis, or 0 when nothing is prepared. */
    val positionMs: Int
        get() =
            synchronized(lock) {
                try {
                    player?.currentPosition?.coerceAtLeast(0) ?: 0
                } catch (expected: IllegalStateException) {
                    Log.debug(TAG, "MediaPlayer.currentPosition threw IllegalStateException", expected)
                    0
                }
            }

    /** Total duration of the prepared file in millis, or 0 when unprepared. */
    val durationMs: Int
        get() =
            synchronized(lock) {
                try {
                    player?.duration?.coerceAtLeast(0) ?: 0
                } catch (expected: IllegalStateException) {
                    Log.debug(TAG, "MediaPlayer.duration threw IllegalStateException", expected)
                    0
                }
            }

    /**
     * Prepares [file] for playback (call off the main thread); returns false
     * when the file cannot be played or [release] raced with preparation.
     */
    fun prepare(file: File): Boolean {
        val gen =
            synchronized(lock) {
                releaseLocked()
                ++generation
            }
        if (!file.isFile) {
            Log.status(TAG, "Recording file missing or not a regular file")
            return false
        }
        val created = MediaPlayer()
        val prepared =
            try {
                created.setDataSource(file.absolutePath)
                created.setOnCompletionListener {
                    mainHandler.post {
                        if (isCurrentGeneration(gen)) onCompletion()
                    }
                }
                created.setOnErrorListener { _, what, extra ->
                    Log.error(TAG, "MediaPlayer async error what=$what extra=$extra")
                    synchronized(lock) {
                        if (generation == gen) releaseLocked()
                    }
                    mainHandler.post {
                        if (isCurrentGeneration(gen)) onError()
                    }
                    true
                }
                created.prepare()
                true
            } catch (expected: IOException) {
                Log.error(TAG, "I/O error preparing MediaPlayer", expected)
                releaseMediaPlayer(created)
                false
            } catch (expected: RuntimeException) {
                Log.error(TAG, "Runtime error preparing MediaPlayer", expected)
                releaseMediaPlayer(created)
                false
            }
        if (!prepared) return false
        return synchronized(lock) {
            if (generation != gen) {
                releaseMediaPlayer(created)
                false
            } else {
                player = created
                true
            }
        }
    }

    /** Starts or resumes playback; returns false when nothing is prepared or start fails. */
    fun play(): Boolean =
        synchronized(lock) {
            val active = player ?: return false
            try {
                active.start()
                true
            } catch (expected: IllegalStateException) {
                Log.error(TAG, "MediaPlayer.start failed", expected)
                false
            }
        }

    fun pause() {
        synchronized(lock) {
            val active = player ?: return
            try {
                if (active.isPlaying) active.pause()
            } catch (expected: IllegalStateException) {
                Log.debug(TAG, "MediaPlayer.pause failed", expected)
            }
        }
    }

    /** Seeks within the prepared file, clamped by MediaPlayer itself. */
    fun seekTo(positionMs: Int) {
        synchronized(lock) {
            val active = player ?: return
            try {
                active.seekTo(positionMs.coerceAtLeast(0))
            } catch (expected: IllegalStateException) {
                Log.debug(TAG, "MediaPlayer.seekTo failed", expected)
            }
        }
    }

    /** Stops playback and releases the player; safe to call repeatedly. */
    fun release() {
        synchronized(lock) {
            ++generation
            releaseLocked()
        }
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun isCurrentGeneration(gen: Long): Boolean = synchronized(lock) { generation == gen }

    private fun releaseLocked() {
        player?.let(::releaseMediaPlayer)
        player = null
    }

    private fun releaseMediaPlayer(active: MediaPlayer) {
        try {
            if (active.isPlaying) active.stop()
        } catch (expected: IllegalStateException) {
            Log.debug(TAG, "MediaPlayer.stop failed during release", expected)
        }
        try {
            active.release()
        } catch (expected: RuntimeException) {
            Log.debug(TAG, "MediaPlayer.release failed", expected)
        }
    }

    /** Logging tag for [AudioPlayer]. */
    private companion object {
        const val TAG = "AudioPlayer"
    }
}
