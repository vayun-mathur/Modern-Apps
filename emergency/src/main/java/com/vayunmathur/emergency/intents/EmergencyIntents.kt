package com.vayunmathur.emergency.intents

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.BadParcelableException
import android.os.Bundle
import android.provider.ContactsContract
import com.vayunmathur.emergency.Route
import com.vayunmathur.emergency.notifications.SosActionReceiver
import com.vayunmathur.library.log.Log

private const val TAG = "EmergencyIntents"

/**
 * Validated contracts for every exported entry point and external IPC input in `:emergency`.
 *
 * All exported activities, aliases, broadcast receivers, and providers validate incoming
 * intents, bundles, and URIs here before consuming them. In particular, when the device is
 * locked (`isDeviceLocked == true`), [resolveMainRoute] strictly forces the read-only
 * [Route.ViewInfo] destination so the editor can never be opened over the lock screen.
 */
object EmergencyIntents {
    const val ACTION_EDIT_EMERGENCY_INFO = "android.settings.EDIT_EMERGENCY_INFO"
    const val ACTION_EDIT_MEDICAL_INFO = "android.emergency.EDIT_MEDICAL_INFO"
    const val ACTION_EMERGENCY_ASSISTANCE = "android.telephony.action.EMERGENCY_ASSISTANCE"

    const val EXTRA_REMAINING_MS = "STATE_MILLIS_LEFT"
    const val EXTRA_DEADLINE_MS = "STATE_DEADLINE_WALL_MS"

    /** Upper bound on an SOS countdown duration (24 hours) so malformed extras cannot wedge SOS. */
    const val MAX_SOS_COUNTDOWN_MS = 24L * 60L * 60L * 1000L

    /** Maximum length of a user-configured emergency number override. */
    const val MAX_NUMBER_OVERRIDE_LENGTH = 32

    const val SETTING_ON = 1
    const val SETTING_OFF = 0

    private val ALLOWED_NUMBER_CHARS =
        setOf(
            '0',
            '1',
            '2',
            '3',
            '4',
            '5',
            '6',
            '7',
            '8',
            '9',
            '*',
            '#',
            '+',
            '-',
            ' ',
            '(',
            ')',
        )

    /**
     * Resolves the destination for [com.vayunmathur.emergency.MainActivity].
     *
     * When [isDeviceLocked] is true, the lock-screen surface is strictly read-only and always
     * resolves to [Route.ViewInfo], regardless of the incoming intent action.
     */
    fun resolveMainRoute(
        intent: Intent?,
        isDeviceLocked: Boolean,
    ): Route {
        if (isDeviceLocked) return Route.ViewInfo
        val action =
            try {
                intent?.action
            } catch (e: BadParcelableException) {
                Log.status(TAG, "malformed intent action; falling back to ViewInfo", e)
                null
            } catch (e: IllegalArgumentException) {
                Log.status(TAG, "unreadable intent action; falling back to ViewInfo", e)
                null
            }
        return when (action) {
            ACTION_EDIT_EMERGENCY_INFO, ACTION_EDIT_MEDICAL_INFO -> Route.EditInfo
            else -> Route.ViewInfo
        }
    }

    /**
     * Extracts and bounds the remaining SOS countdown duration in milliseconds from [intent].
     *
     * Returns `-1L` when no explicit duration or deadline is present (use default), `0L` when
     * a deadline has already elapsed, or a clamped duration in `0..MAX_SOS_COUNTDOWN_MS`.
     */
    fun parseSosRemainingMillis(
        intent: Intent?,
        nowMillis: Long,
    ): Long {
        if (intent == null) return -1L
        val deadline = readLongExtraSafe(intent, EXTRA_DEADLINE_MS)
        if (deadline > 0L) {
            return (deadline - nowMillis).coerceIn(0L, MAX_SOS_COUNTDOWN_MS)
        }
        val remaining = readLongExtraSafe(intent, EXTRA_REMAINING_MS)
        return clampSosRemainingMillis(remaining)
    }

    /** Clamps a raw remaining countdown duration while preserving negative sentinels as `-1L`. */
    fun clampSosRemainingMillis(remainingMillis: Long): Long =
        if (remainingMillis < 0L) -1L else remainingMillis.coerceAtMost(MAX_SOS_COUNTDOWN_MS)

    /**
     * Sanitizes a user-configured emergency number override.
     *
     * Returns null when blank or invalid (control chars, non-dialable symbols, excessive length,
     * or no digits), ensuring only safe dialable strings can be stored or passed to Telecom.
     */
    fun sanitizeNumberOverride(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (trimmed.length > MAX_NUMBER_OVERRIDE_LENGTH) return null
        if (!trimmed.all { it in ALLOWED_NUMBER_CHARS }) return null
        if (trimmed.none { it in '0'..'9' }) return null
        return trimmed
    }

    /**
     * Parses a required binary toggle (`0` or `1`) from a [GestureProvider] call bundle.
     *
     * Returns null when [extras] is null, missing [key], or malformed so callers deny the write
     * instead of silently writing 0.
     */
    fun parseBinarySetting(
        extras: Bundle?,
        key: String,
    ): Int? {
        if (extras == null) return null
        return try {
            if (!extras.containsKey(key)) return null
            if (extras.getInt(key, SETTING_OFF) == SETTING_OFF) SETTING_OFF else SETTING_ON
        } catch (e: BadParcelableException) {
            Log.status(TAG, "malformed bundle extra for $key", e)
            null
        } catch (e: ClassCastException) {
            Log.status(TAG, "wrong bundle extra type for $key", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "unreadable bundle extra for $key", e)
            null
        }
    }

    /** True only when [uri] targets Android's Contacts provider over `content://`. */
    fun isValidContactsUri(uri: Uri?): Boolean =
        uri != null &&
            uri.scheme == ContentResolver.SCHEME_CONTENT &&
            uri.authority == ContactsContract.AUTHORITY

    /** True only for actions owned by [SosActionReceiver]. */
    fun isAllowedSosBroadcastAction(action: String?): Boolean =
        action == SosActionReceiver.ACTION_MAKE_CALL ||
            action == SosActionReceiver.ACTION_CANCEL_COUNTDOWN

    private fun readLongExtraSafe(
        intent: Intent,
        key: String,
    ): Long =
        try {
            intent.getLongExtra(key, -1L)
        } catch (e: BadParcelableException) {
            Log.status(TAG, "malformed SOS extra $key", e)
            -1L
        } catch (e: ClassCastException) {
            Log.status(TAG, "wrong SOS extra type for $key", e)
            -1L
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "unreadable SOS extra $key", e)
            -1L
        }
}
