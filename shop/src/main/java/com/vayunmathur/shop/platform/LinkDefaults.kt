package com.vayunmathur.shop.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.provider.Settings
import androidx.core.net.toUri
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.shop.R
import com.vayunmathur.shop.data.ShopPrefs

/**
 * Merchant links are declared without verification (we can't host assetlinks on merchant
 * sites), so Android only opens them here after the user selects them in "Open by default".
 */
object LinkDefaults {
    private const val TAG = "LinkDefaults"
    private const val KEY_DISMISSED = "dismissed"

    fun shouldPrompt(context: Context): Boolean {
        if (ShopPrefs.getBoolean(ShopPrefs.linkDefaults(context), KEY_DISMISSED, default = false)) return false
        val manager = context.getSystemService(DomainVerificationManager::class.java) ?: return false
        val state =
            try {
                manager.getDomainVerificationUserState(context.packageName)
            } catch (e: PackageManager.NameNotFoundException) {
                Log.status(TAG, "domain verification state lookup failed: ${e::class.simpleName}")
                null
            } catch (e: SecurityException) {
                Log.status(TAG, "domain verification state lookup denied: ${e::class.simpleName}")
                null
            } catch (e: IllegalStateException) {
                Log.status(TAG, "domain verification state unavailable: ${e::class.simpleName}")
                null
            } ?: return false
        return state.hostToStateMap.values.any { it == DomainVerificationUserState.DOMAIN_STATE_NONE }
    }

    fun openSettings(context: Context) {
        dismiss(context)
        val packageUri = "package:${context.packageName}".toUri()
        val openByDefault =
            Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, packageUri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val appDetails =
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!tryStartActivity(context, openByDefault) && !tryStartActivity(context, appDetails)) {
            AppMessages.show(context.getString(R.string.settings_no_app))
        }
    }

    fun dismiss(context: Context) {
        ShopPrefs.putBoolean(ShopPrefs.linkDefaults(context), KEY_DISMISSED, true)
    }

    private fun tryStartActivity(
        context: Context,
        intent: Intent,
    ): Boolean =
        try {
            context.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            Log.status(TAG, "settings activity unavailable: ${e::class.simpleName}")
            false
        } catch (e: SecurityException) {
            Log.status(TAG, "settings activity denied: ${e::class.simpleName}")
            false
        }
}
