package com.vayunmathur.library.rageshake

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/**
 * Shared IPC contract between [SystemRageshakeClient] (inside every app via
 * `:library:rageshake`) and the standalone MAOS system rageshake provider
 * (`com.vayunmathur.rageshake`).
 *
 * The protocol intentionally carries zero sensor samples: clients send only a
 * reply-to `Messenger` on bind/unbind, and receive a single empty [MSG_SHAKE]
 * message when a firm shake pattern completes.
 */
object RageshakeContract {
    const val ACTION_RAGESHAKE_SERVICE = "com.vayunmathur.maos.action.RAGESHAKE_SERVICE"

    /** Client → service: subscribe `msg.replyTo` to shake events. */
    const val MSG_REGISTER = 1

    /** Client → service: unsubscribe `msg.replyTo` from shake events. */
    const val MSG_UNREGISTER = 2

    /** Service → client: a firm shake gesture was recognised. */
    const val MSG_SHAKE = 3

    /**
     * Resolves a preinstalled system service handling [ACTION_RAGESHAKE_SERVICE],
     * or null on non-MAOS devices (and refuses non-system/sideloaded providers).
     */
    fun resolveSystemService(context: Context): ComponentName? {
        val intent = Intent(ACTION_RAGESHAKE_SERVICE)
        val matches = context.packageManager.queryIntentServices(intent, PackageManager.MATCH_SYSTEM_ONLY)
        val serviceInfo = matches.firstOrNull()?.serviceInfo ?: return null
        return ComponentName(serviceInfo.packageName, serviceInfo.name)
    }
}
