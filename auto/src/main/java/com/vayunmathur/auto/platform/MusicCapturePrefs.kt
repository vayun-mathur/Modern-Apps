package com.vayunmathur.auto.platform

import android.content.Context
import com.vayunmathur.auto.data.AutoPrefs

/**
 * Persists the music-capture consent switch.
 *
 * Consent is device-level, not session-level: it survives disconnects and
 * service restarts, and the ch5 music feed reads it as the source of truth
 * alongside the runtime MediaProjection grant. Defaults to false -- music
 * never leaves the phone until the user opts in (fail-closed).
 * Delegates storage and corruption recovery to [AutoPrefs].
 */
object MusicCapturePrefs {
    fun isMusicCaptureConsented(context: Context): Boolean = AutoPrefs.isMusicCaptureConsented(context)

    fun setMusicCaptureConsented(
        context: Context,
        consented: Boolean,
    ) {
        AutoPrefs.setMusicCaptureConsented(context, consented)
    }
}
