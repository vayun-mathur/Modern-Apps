package com.vayunmathur.email.data

import android.content.Context
import androidx.core.content.edit
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * App-wide preferences that belong to no particular account.
 *
 * Account settings live on the account row in Room, and the various workers
 * keep their own bookkeeping in private [android.content.SharedPreferences]
 * files. This is the third thing: a handful of user-facing choices that apply
 * to every account, read from composables that have a [Context] and nothing
 * else.
 *
 * A single instance per process so every reader observes the same
 * [StateFlow] - two instances would each hold their own copy of the value and
 * only one of them would update when the switch is flipped.
 */
class EmailSettings private constructor(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _loadRemoteImages = MutableStateFlow(readBoolean(KEY_LOAD_REMOTE_IMAGES, false))

    /**
     * Whether to fetch remote images without asking.
     *
     * Off by default: a remote image in a mail is a read receipt for the
     * sender, so turning them on is a choice the user has to make rather than
     * one made for them. When on, the "Remote images blocked" bar never
     * appears and messages render complete on open.
     */
    val loadRemoteImages: StateFlow<Boolean> = _loadRemoteImages.asStateFlow()

    fun setLoadRemoteImages(enabled: Boolean) {
        writeBoolean(KEY_LOAD_REMOTE_IMAGES, enabled)
        _loadRemoteImages.value = enabled
    }

    private val _hasAskedNotifications =
        MutableStateFlow(readBoolean(KEY_HAS_ASKED_NOTIFICATIONS, false))

    /** Whether the one-time contextual notification ask has already fired. */
    val hasAskedNotifications: StateFlow<Boolean> = _hasAskedNotifications.asStateFlow()

    fun setHasAskedNotifications() {
        writeBoolean(KEY_HAS_ASKED_NOTIFICATIONS, true)
        _hasAskedNotifications.value = true
    }

    private fun readBoolean(key: String, default: Boolean): Boolean =
        try {
            prefs.getBoolean(key, default)
        } catch (e: ClassCastException) {
            Log.status(TAG, "Corrupted preference '$key'; resetting to default ($default)", e)
            writeBoolean(key, default)
            default
        }

    private fun writeBoolean(key: String, value: Boolean) {
        try {
            prefs.edit { putBoolean(key, value) }
        } catch (ignored: Exception) {
            Log.status(TAG, "Failed to persist preference '$key': ${ignored.message}", ignored)
        }
    }

    /** Holds preference keys and defaults for email settings. */
    companion object {
        private const val TAG = "EmailSettings"
        /** SharedPreferences file name; also the key/value backup pref name. */
        const val PREFS_NAME = "email_settings"
        private const val KEY_LOAD_REMOTE_IMAGES = "load_remote_images"
        private const val KEY_HAS_ASKED_NOTIFICATIONS = "has_asked_notifications"

        @Volatile
        private var instance: EmailSettings? = null

        fun get(context: Context): EmailSettings =
            instance ?: synchronized(this) {
                instance ?: EmailSettings(context).also { instance = it }
            }
    }
}
