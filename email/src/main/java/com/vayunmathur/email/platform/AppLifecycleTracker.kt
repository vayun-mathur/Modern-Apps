package com.vayunmathur.email.platform

import androidx.core.content.edit
import com.vayunmathur.library.log.Log

/**
 * Simple process-wide flag indicating whether the email app is currently in
 * the foreground (any activity at or above STARTED). Set from `MainActivity`'s
 * `onStart` / `onStop`. The sync worker reads this to suppress notifications
 * when the user is actively viewing the app.
 *
 * Also provides [tryStartIdleIfForeground] which is the safe entry point to
 * restart IDLE after boot when [BootReceiver] deferred it on S+. Called from
 * MainActivity.onStart when `idle_restart_pending` pref is set.
 */
object AppLifecycleTracker {
    @Volatile
    var isAppInForeground: Boolean = false

    /**
     * If the app is in foreground and a deferred IDLE restart is pending
     * (set by BootReceiver on S+), attempt to start ImapIdleService.
     * Returns true if start was attempted (regardless of success).
     */
    fun tryStartIdleIfForeground(context: android.content.Context): Boolean {
        if (!isAppInForeground) return false
        val prefs = context.getSharedPreferences(BootReceiver.PREFS, android.content.Context.MODE_PRIVATE)
        val pending = try {
            prefs.getBoolean(BootReceiver.KEY_PENDING, false)
        } catch (e: ClassCastException) {
            Log.status(TAG, "Corrupted idle pending flag; resetting", e)
            prefs.edit { remove(BootReceiver.KEY_PENDING) }
            false
        }
        if (!pending) return false

        // Clear pending first to avoid loops, attempt start
        val started = com.vayunmathur.email.data.ImapIdleService.start(context)
        if (started) {
            prefs.edit { remove(BootReceiver.KEY_PENDING) }
        } else {
            // Schedule retry worker if direct start failed
            try {
                com.vayunmathur.email.data.ImapIdleRetryWorker.schedule(context)
            } catch (ignored: Exception) {
                Log.status(TAG, "Failed to schedule ImapIdleRetryWorker: ${ignored.message}", ignored)
            }
        }
        return true
    }

    private const val TAG = "AppLifecycleTracker"
}
