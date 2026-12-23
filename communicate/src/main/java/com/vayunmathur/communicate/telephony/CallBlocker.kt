package com.vayunmathur.communicate.telephony

import android.Manifest
import android.content.Context
import com.vayunmathur.communicate.data.CommunicatePrefs
import com.vayunmathur.communicate.data.CommunicateRepository
import com.vayunmathur.communicate.data.findContactName
import com.vayunmathur.communicate.data.hasPermission
import com.vayunmathur.communicate.domain.isCallBlocked
import com.vayunmathur.library.log.Log

/**
 * Resolves the user's call-blocking mode and explicit blocklist against one
 * incoming caller, for the telephony surfaces that can reject a call.
 *
 * Without READ_CONTACTS the saved-contact lookup finds nothing, so
 * non-contact blocking would reject every dialable caller; in that case
 * dialable callers are treated as saved while explicit blocklist entries
 * and hidden-number blocking still apply.
 */
object CallBlocker {
    private const val TAG = "CallBlocker"

    /**
     * Whether the caller identified by [number] (null/blank = hidden) should
     * be blocked. Reads the mirrored preferences synchronously and performs
     * the contacts lookup on the calling thread, so call it off the main
     * thread (the ring path already does its contact lookup this way).
     */
    fun isBlocked(
        context: Context,
        number: String?,
    ): Boolean {
        val prefs = CommunicatePrefs.get(context)
        val blocked = isCallBlocked(
            number,
            isSavedContact(context, number),
            prefs.callBlockingMode(),
            prefs.blockedNumbers(),
        )
        if (blocked) Log.status(TAG, "blocking incoming call (hidden=${number.isNullOrBlank()})")
        return blocked
    }

    /** Suspend variant that awaits preference hydration (cold-start services). */
    suspend fun isBlockedAwait(
        context: Context,
        number: String?,
    ): Boolean {
        val prefs = CommunicatePrefs.get(context)
        return isCallBlocked(
            number,
            isSavedContact(context, number),
            prefs.callBlockingModeAwait(),
            prefs.blockedNumbersAwait(),
        )
    }

    /**
     * Whether [number] is in the user's contacts. When contacts cannot be
     * read the caller is treated as saved, so non-contact blocking (which
     * would otherwise reject every dialable caller) stays inert while
     * hidden-number blocking and the explicit blocklist continue to apply.
     */
    private fun isSavedContact(
        context: Context,
        number: String?,
    ): Boolean {
        if (number.isNullOrBlank()) return false
        if (!context.hasPermission(Manifest.permission.READ_CONTACTS)) return true
        return CommunicateRepository.findContactName(context, number) != null
    }
}
