package com.vayunmathur.vpn.platform

import android.content.Context
import com.vayunmathur.vpn.data.VpnPrefs
import kotlinx.coroutines.flow.Flow

/**
 * Packages the user has chosen to keep off the tunnel ("split tunnelling").
 *
 * Applied at tunnel setup via `VpnService.Builder.addDisallowedApplication`, which is
 * all-or-nothing per package and cannot be combined with `addAllowedApplication`.
 *
 * Caveat worth knowing about: if the user turns on **Block connections without VPN**
 * (lockdown) in Android's system VPN settings, the platform drops any traffic that isn't
 * inside the tunnel. Bypassed apps are by definition outside it, so they lose network
 * access entirely rather than falling back to the normal connection. There is no public
 * API to read the lockdown flag, so the UI warns rather than detects — see BypassListPage.
 */
object BypassList {
    /** DataStore key holding the set of bypassed package names. */
    const val KEY: String = VpnPrefs.BYPASS_PACKAGES_KEY

    fun flow(context: Context): Flow<Set<String>> = VpnPrefs.bypassPackagesFlow(context)

    /** Await-based read: the tunnel service can start before DataStore has hydrated. */
    suspend fun load(context: Context): Set<String> = VpnPrefs.loadBypassPackages(context)

    fun setBypassed(
        context: Context,
        packageName: String,
        bypassed: Boolean,
    ) {
        VpnPrefs.setBypassed(context, packageName, bypassed)
    }
}
