package com.vayunmathur.games.minesweeper.platform

import android.content.Context
import android.content.res.Resources
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import com.vayunmathur.games.minesweeper.R
import com.vayunmathur.library.log.Log
import java.io.IOException

/**
 * Plays the mine-explosion sound. Injected into the ViewModel so tests can
 * substitute a fake and pin exactly when the sound fires.
 */
interface ExplosionSoundPlayer {
    /** Starts the explosion sound. Playback itself is asynchronous. */
    fun playExplosion()

    /** Releases any player held for an in-flight sound. Called when the owner is cleared. */
    fun release() {}
}

/** Whether an explosion may sound under the device's ringer mode. Silent and vibrate stay silent. */
internal fun isExplosionAllowedForRingerMode(ringerMode: Int): Boolean = ringerMode == AudioManager.RINGER_MODE_NORMAL

/**
 * [ExplosionSoundPlayer] backed by the bundled `res/raw/mine_explosion.wav`.
 *
 * The asset is generated locally: a seeded noise burst plus a pitch-falling thump rendered to PCM
 * with no downloaded sample and no third-party audio dependency.
 *
 * A fresh [MediaPlayer] is prepared asynchronously per explosion (so the main thread never blocks
 * on resource decoding) and released on completion, error, or owner teardown.
 */
class AndroidExplosionSoundPlayer(
    context: Context,
) : ExplosionSoundPlayer {
    private val appContext = context.applicationContext
    private val lock = Any()
    private var player: MediaPlayer? = null

    override fun playExplosion() {
        release()
        val created = MediaPlayer()
        try {
            created.setAudioAttributes(
                AudioAttributes
                    .Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            val afd =
                appContext.resources.openRawResourceFd(R.raw.mine_explosion) ?: run {
                    created.release()
                    return
                }
            afd.use { fd ->
                created.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
            }
            created.setOnPreparedListener { mp ->
                val shouldStart = synchronized(lock) { player === mp }
                if (shouldStart) {
                    try {
                        mp.start()
                    } catch (e: IllegalStateException) {
                        Log.error(TAG, "Failed to start explosion sound", e)
                        releasePlayer(mp)
                    }
                } else {
                    mp.release()
                }
            }
            created.setOnCompletionListener { mp -> releasePlayer(mp) }
            created.setOnErrorListener { mp, what, extra ->
                Log.error(TAG, "Explosion MediaPlayer error (what=$what, extra=$extra)")
                releasePlayer(mp)
                true
            }
            synchronized(lock) {
                player = created
            }
            created.prepareAsync()
        } catch (e: IOException) {
            Log.error(TAG, "Failed to load explosion sound resource", e)
            releasePlayer(created)
        } catch (e: IllegalArgumentException) {
            Log.error(TAG, "Invalid explosion sound data source", e)
            releasePlayer(created)
        } catch (e: SecurityException) {
            Log.error(TAG, "Permission denied loading explosion sound resource", e)
            releasePlayer(created)
        } catch (e: IllegalStateException) {
            Log.error(TAG, "Invalid MediaPlayer state preparing explosion sound", e)
            releasePlayer(created)
        } catch (e: Resources.NotFoundException) {
            Log.error(TAG, "Explosion sound resource not found", e)
            releasePlayer(created)
        }
    }

    override fun release() {
        val current =
            synchronized(lock) {
                val p = player
                player = null
                p
            }
        safeRelease(current)
    }

    private fun releasePlayer(target: MediaPlayer) {
        synchronized(lock) {
            if (player === target) player = null
        }
        safeRelease(target)
    }

    private fun safeRelease(target: MediaPlayer?) {
        if (target == null) return
        try {
            target.release()
        } catch (e: IllegalStateException) {
            Log.error(TAG, "Failed to release explosion MediaPlayer", e)
        }
    }

    private companion object {
        const val TAG = "ExplosionSoundPlayer"
    }
}
