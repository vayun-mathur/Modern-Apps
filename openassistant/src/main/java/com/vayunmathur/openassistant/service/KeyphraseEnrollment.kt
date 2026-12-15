package com.vayunmathur.openassistant.service

import android.hardware.soundtrigger.SoundTrigger
import android.os.Process
import com.vayunmathur.openassistant.domain.EnrollmentModelData
import java.util.Locale
import java.util.UUID

/**
 * Constants and model construction for wake-word keyphrase enrollment.
 *
 * Enrollment is driven from Settings through this app's own
 * voice-interaction service: [WakeWordController.enrollKeyphrase] stores
 * the model built here via the service's KeyphraseModelManager, whose
 * server-side authorisation is "the active voice-interaction service
 * holding MANAGE_VOICE_KEYPHRASES". The detector then finds the model
 * by keyphrase text + locale (its availability flips to LISTENING) and
 * starts recognition by the enrolled keyphrase's ID, so the ID, text
 * and locale here must stay in sync with the detector creation in
 * [WakeWordController].
 */
object KeyphraseEnrollment {
    /** Keyphrase ID carried by the enrolled model. */
    const val KEYPHRASE_ID: Int = 101

    /** Locale the keyphrase is enrolled for; matches the detector's. */
    val LOCALE: Locale = Locale.US

    /**
     * Builds the sound model to store for [samples] (PCM16 recordings of
     * the keyphrase, in order) for the current user. The model UUID is
     * random per enrollment; re-enrollment replaces the stored model for
     * the same keyphrase ID + locale + user.
     */
    fun buildModel(samples: List<ByteArray>): SoundTrigger.KeyphraseSoundModel {
        // UserHandle.PER_USER_RANGE (hidden): uids are allocated per user
        // in blocks of 100000, so this is UserHandle.myUserId().
        val userId = Process.myUid() / 100_000
        val keyphrase =
            SoundTrigger.Keyphrase(
                KEYPHRASE_ID,
                SoundTrigger.RECOGNITION_MODE_VOICE_TRIGGER,
                LOCALE,
                WakeWordController.KEYPHRASE,
                intArrayOf(userId),
            )
        return SoundTrigger.KeyphraseSoundModel(
            UUID.randomUUID(),
            UUID(0L, 0L),
            EnrollmentModelData.combine(samples),
            arrayOf(keyphrase),
        )
    }
}
