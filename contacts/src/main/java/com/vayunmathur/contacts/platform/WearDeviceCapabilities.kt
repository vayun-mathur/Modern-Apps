package com.vayunmathur.contacts.platform

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.vayunmathur.contacts.sync.WearLinkBridge

/** What this watch hardware/software can actually do, probed honestly at runtime. */
data class WearDeviceCapabilities(
    val hasTelephony: Boolean = false,
    val hasDialer: Boolean = false,
    val hasSmsHandler: Boolean = false,
    val hasEmailHandler: Boolean = false,
    val phoneReachable: Boolean = false,
    /** A Meet video-call handler is installed on the watch itself. */
    val hasVideoHandler: Boolean = false,
) {
    /** WearActionPolicy input: a watch call needs telephony AND a dialer handler. */
    val canCallOnWatch: Boolean get() = hasTelephony && hasDialer
}


/** Probes watch telephony, messaging/video handlers, and conduit phone reachability. */
object WearDeviceCapabilitiesProbe {

    /** Synchronous handler/telephony probe (cheap PackageManager queries). */
    fun probeHandlers(context: Context): WearDeviceCapabilities {
        val pm = context.packageManager
        return WearDeviceCapabilities(
            hasTelephony = pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY),
            hasDialer = resolves(context, Intent(Intent.ACTION_DIAL, Uri.parse("tel:0"))),
            hasSmsHandler = resolves(context, Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:0"))),
            hasEmailHandler = resolves(context, Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:a@b.c"))),
            hasVideoHandler = resolves(
                context,
                Intent("com.google.android.apps.tachyon.action.CALL").apply {
                    data = Uri.parse("tel:0")
                    setPackage(PackageUtils.GOOGLE_MEET_PACKAGE)
                },
            ),
        )
    }

    /** Full probe including whether a WearLink phone session is currently live. */
    suspend fun probe(context: Context): WearDeviceCapabilities {
        val base = probeHandlers(context)
        val reachable = runCatching { WearLinkBridge.isConnected(context) }.getOrDefault(false)
        return base.copy(phoneReachable = reachable)
    }

    private fun resolves(context: Context, intent: Intent): Boolean =
        runCatching {
            context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) != null
        }.getOrDefault(false)
}
