package com.vayunmathur.emergency.platform

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import androidx.core.content.getSystemService
import com.vayunmathur.library.log.Log

private const val TAG = "EmergencySosSound"

/**
 * The SOS warning sound.
 *
 * Mirrors GrapheneOS's `EmergencyActionAlarmHelper`: while the countdown runs, the alarm
 * stream is maxed and a warning tone plays; on stop the user's volume is restored.
 */
class SosSound(
    private val context: Context,
) {
    private var tone: ToneGenerator? = null
    private var savedVolume = UNKNOWN_VOLUME
    private var resetNeeded = false

    /** Starts the warning tone; no-op when the SOS sound is disabled. */
    fun play() {
        if (!GestureProvider.isSoundEnabledStatic(context)) return
        if (tone != null) return
        val audio = context.getSystemService<AudioManager>() ?: return
        try {
            if (savedVolume == UNKNOWN_VOLUME) {
                savedVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
            }
            resetNeeded = true
            audio.setStreamVolume(
                AudioManager.STREAM_ALARM,
                audio.getStreamMaxVolume(AudioManager.STREAM_ALARM),
                0,
            )
            ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME).also {
                tone = it
                // Loop the emergency-ringback tone for the whole countdown; stop() ends it.
                it.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK)
            }
        } catch (e: SecurityException) {
            Log.status(TAG, "could not start the SOS warning tone", e)
            stop()
        } catch (e: IllegalStateException) {
            Log.status(TAG, "could not start the SOS warning tone", e)
            stop()
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "could not start the SOS warning tone", e)
            stop()
        } catch (e: UnsupportedOperationException) {
            Log.status(TAG, "could not start the SOS warning tone", e)
            stop()
        }
    }

    /** Returns the alarm volume the user had before [play] maxed it, or -1 when unknown. */
    fun userAlarmVolume(): Int = savedVolume

    /** Stops the tone and restores the user's alarm volume. */
    fun stop() {
        try {
            tone?.stopTone()
        } catch (e: IllegalStateException) {
            Log.debug(TAG, "could not stop the SOS warning tone", e)
        }
        try {
            tone?.release()
        } catch (e: IllegalStateException) {
            Log.debug(TAG, "could not release the SOS tone generator", e)
        }
        tone = null
        if (resetNeeded && savedVolume != UNKNOWN_VOLUME) {
            val audio = context.getSystemService<AudioManager>()
            try {
                audio?.setStreamVolume(AudioManager.STREAM_ALARM, savedVolume, 0)
            } catch (e: SecurityException) {
                Log.status(TAG, "could not restore the alarm volume", e)
            } catch (e: IllegalStateException) {
                Log.status(TAG, "could not restore the alarm volume", e)
            }
            resetNeeded = false
        }
    }

    /** Volume sentinel for [SosSound] when no prior alarm volume was saved. */
    companion object {
        const val UNKNOWN_VOLUME = -1
    }
}
