package com.vayunmathur.communicate.domain

/**
 * Call-blocking mode governing incoming calls not on the user's explicit
 * individual blocklist.
 *
 * - [OFF]: allow incoming calls unless the caller is on the individual blocklist.
 * - [BLOCK_HIDDEN]: block hidden/private callers with no caller ID.
 * - [BLOCK_NON_CONTACTS]: block hidden/private callers and any dialable caller
 *   not saved in Contacts.
 */
enum class CallBlockingMode {
    OFF,
    BLOCK_HIDDEN,
    BLOCK_NON_CONTACTS,
    ;

    /** Whether automatic call blocking is currently active. */
    val isActive: Boolean get() = this != OFF

    /** Persistence decoding, legacy preference migration, and Quick Settings toggle math. */
    companion object {
        /** Parse a persisted mode name, returning null when unset or unrecognized. */
        fun fromPersisted(raw: String?): CallBlockingMode? {
            if (raw.isNullOrBlank()) return null
            return entries.firstOrNull { it.name == raw }
        }

        /**
         * Migrate from the legacy two-boolean preferences
         * (`block_unsaved_numbers`, `block_hidden_numbers`) to a single [CallBlockingMode].
         * Blocking unknown/unsaved callers takes precedence because [BLOCK_NON_CONTACTS]
         * blocks both hidden callers and unsaved numbers.
         */
        fun fromLegacy(
            blockUnknown: Boolean,
            blockHidden: Boolean,
        ): CallBlockingMode = when {
            blockUnknown -> BLOCK_NON_CONTACTS
            blockHidden -> BLOCK_HIDDEN
            else -> OFF
        }

        /**
         * Compute the next `(mode, lastActiveMode)` pair when the Quick Settings tile is tapped.
         *
         * - When [current] is active, switches to [OFF] and remembers [current] as `lastActiveMode`.
         * - When [current] is [OFF], restores [lastActive] if it is active, otherwise defaults to
         *   [BLOCK_NON_CONTACTS].
         */
        fun toggle(
            current: CallBlockingMode,
            lastActive: CallBlockingMode,
        ): Pair<CallBlockingMode, CallBlockingMode> = if (current != OFF) {
            OFF to current
        } else {
            val restored = lastActive.takeIf { it != OFF } ?: BLOCK_NON_CONTACTS
            restored to restored
        }
    }
}
