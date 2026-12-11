package com.vayunmathur.auto.platform

import android.content.ComponentName
import android.content.Context
import com.vayunmathur.auto.data.AutoPrefs

/**
 * Car apps that rejected our handshake, keyed to the app version that refused.
 *
 * A rejection is the app's host validator turning us away (Google Messages only
 * allows Google's Android Auto), so retrying every session is pointless. An app
 * update clears the verdict, since a new version may allow us.
 * Delegates storage and corruption recovery to [AutoPrefs].
 */
object RefusedCarApps {
    fun isRefused(
        context: Context,
        component: ComponentName,
    ): Boolean {
        val refusedAt = AutoPrefs.refusedVersion(context, component.flattenToString())
        return refusedAt != AutoPrefs.NOT_REFUSED && refusedAt == versionCode(context, component.packageName)
    }

    fun markRefused(
        context: Context,
        component: ComponentName,
    ) {
        val version = versionCode(context, component.packageName) ?: return
        AutoPrefs.markRefusedVersion(context, component.flattenToString(), version)
    }

    private fun versionCode(
        context: Context,
        packageName: String,
    ): Long? =
        runCatching {
            context.packageManager.getPackageInfo(packageName, 0).longVersionCode
        }.getOrNull()
}
