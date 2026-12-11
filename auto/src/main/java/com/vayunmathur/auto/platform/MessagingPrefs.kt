package com.vayunmathur.auto.platform

import android.content.Context
import com.vayunmathur.auto.data.AutoPrefs

/**
 * Persists the messaging-mirror consent switch.
 *
 * Consent is device-level, not session-level: it survives disconnects and
 * service restarts, and both the notification listener (which decides whether
 * to post at all) and the ch14 owner (which decides whether to send) read it
 * as the source of truth. Defaults to false -- mirroring is fail-closed.
 * Delegates storage and corruption recovery to [AutoPrefs].
 */
object MessagingPrefs {
    fun isMirroringConsented(context: Context): Boolean = AutoPrefs.isMessagingConsented(context)

    fun setMirroringConsented(
        context: Context,
        consented: Boolean,
    ) {
        AutoPrefs.setMessagingConsented(context, consented)
    }
}
