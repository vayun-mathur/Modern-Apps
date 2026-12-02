package com.vayunmathur.games.minesweeper.platform

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import com.vayunmathur.games.minesweeper.R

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
internal fun isExplosionAllowedForRingerMode(ringerMode: Int): Boolean =
    ringerMode == AudioManager.RINGER_MODE_NORMAL

/**
 * [ExplosionSoundPlayer] backed by the bundled `res/raw/mine_explosion.wav`.
 *
 * The asset is generated locally (see the commit that added it): a seeded
 * noise burst plus a pitch-falling thump rendered to PCM by a Python script.
 * No downloaded sample and no third-party audio dependency.
 *
 * A fresh [MediaPlayer] is created per explosion and released on completion
 * or error, so no player leaks or is reused across games. Starting playback
 * is non-blocking; decoding happens in the media framework, off the caller's
 * path beyond the small raw-resource prepare.
 */
class AndroidExplosionSoundPlayer(context: Context) : ExplosionSoundPlayer {

    private val appContext = context.applicationContext
    private var player: MediaPlayer? = null

    override fun playExplosion() {
        release()
        val created = MediaPlayer.create(appContext, R.raw.mine_explosion) ?: return
        player = created
        created.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        created.setOnCompletionListener { it.release(); if (player === it) player = null }
        created.setOnErrorListener { mp, _, _ ->
            mp.release()
            if (player === mp) player = null
            true
        }
        created.start()
    }

    override fun release() {
        player?.release()
        player = null
    }
}
