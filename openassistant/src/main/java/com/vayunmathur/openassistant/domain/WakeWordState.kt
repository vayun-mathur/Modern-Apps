package com.vayunmathur.openassistant.domain

/**
 * User-visible state of the DSP wake-word detector, mapped from the
 * framework's `AlwaysOnHotwordDetector` availability codes (AOSP ABI values,
 * stable across releases) by [fromAvailability]. Persisted by name via
 * `OpenAssistantPrefs`; [fromStored] recovers unknown names to [DISABLED].
 */
enum class WakeWordState {
    /** The user has not enabled the wake word. */
    DISABLED,

    /** Detector created; waiting for the platform's availability callback. */
    STARTING,

    /** No DSP hotword hardware on this device. */
    HARDWARE_UNAVAILABLE,

    /** DSP exists but has no model for our keyphrase/locale. */
    KEYPHRASE_UNSUPPORTED,

    /** A model slot exists but the keyphrase is not enrolled yet. */
    NEEDS_ENROLLMENT,

    /** DSP is armed and listening for the keyphrase. */
    LISTENING,

    /** Recognition paused (e.g. another detector owns the DSP). */
    PAUSED,

    /** Detector creation or recognition failed. */
    ERROR,

    /**
     * The platform denied detector creation for lack of
     * `MANAGE_HOTWORD_DETECTION` (internal|preinstalled) — this install is not
     * preinstalled in the system image, so the grant cannot be made.
     */
    PERMISSION_DENIED,
    ;

    companion object {
        // AlwaysOnHotwordDetector availability codes (frameworks/base ABI).
        private const val AVAILABILITY_HARDWARE_UNAVAILABLE = -2
        private const val AVAILABILITY_KEYPHRASE_UNSUPPORTED = -1
        private const val AVAILABILITY_KEYPHRASE_UNENROLLED = 1
        private const val AVAILABILITY_KEYPHRASE_ENROLLED = 2
        private const val AVAILABILITY_ERROR = 3

        /** Maps a framework availability code to the user-visible state. */
        fun fromAvailability(status: Int): WakeWordState =
            when (status) {
                AVAILABILITY_HARDWARE_UNAVAILABLE -> HARDWARE_UNAVAILABLE
                AVAILABILITY_KEYPHRASE_UNSUPPORTED -> KEYPHRASE_UNSUPPORTED
                AVAILABILITY_KEYPHRASE_UNENROLLED -> NEEDS_ENROLLMENT
                AVAILABILITY_KEYPHRASE_ENROLLED -> LISTENING
                AVAILABILITY_ERROR -> ERROR
                else -> ERROR
            }

        /** Parses a persisted [WakeWordState] name; unknown values disable. */
        fun fromStored(name: String?): WakeWordState =
            entries.firstOrNull { it.name == name } ?: DISABLED
    }
}
