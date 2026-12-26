package com.vayunmathur.globalesim.platform

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.vayunmathur.library.log.Log

private const val TAG = "ApnSettingsLauncher"

internal val APN_SETTINGS_ACTIONS: List<String> =
    listOf(
        Settings.ACTION_APN_SETTINGS,
        Settings.ACTION_DATA_ROAMING_SETTINGS,
        Settings.ACTION_WIRELESS_SETTINGS,
    )

/**
 * Opens Android's Access Point Names settings screen, falling back through
 * Data Roaming settings and Wireless settings when a device omits an earlier
 * activity. Returns true if any settings screen launched, false otherwise.
 */
fun openApnSettings(
    context: Context,
    startActivity: (Intent) -> Unit = context::startActivity,
): Boolean {
    for (action in APN_SETTINGS_ACTIONS) {
        val intent =
            Intent(action).apply {
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
        try {
            startActivity(intent)
            return true
        } catch (expected: ActivityNotFoundException) {
            Log.debug(TAG, "Settings action unavailable: $action")
        } catch (expected: SecurityException) {
            Log.error(TAG, "Denied launching settings action: $action", expected)
        }
    }
    return false
}
