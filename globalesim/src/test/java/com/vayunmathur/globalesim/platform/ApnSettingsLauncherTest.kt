package com.vayunmathur.globalesim.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Unit tests for [openApnSettings] action fallback chain and error safety. */
@RunWith(RobolectricTestRunner::class)
class ApnSettingsLauncherTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun launchesApnSettingsFirstWhenAvailable() {
        val attempted = mutableListOf<String?>()
        val launched =
            openApnSettings(context) { intent ->
                attempted += intent.action
            }
        assertTrue(launched)
        assertEquals(listOf<String?>(Settings.ACTION_APN_SETTINGS), attempted)
    }

    @Test
    fun fallsBackToDataRoamingWhenApnSettingsUnavailable() {
        val attempted = mutableListOf<String?>()
        val launched =
            openApnSettings(context) { intent ->
                attempted += intent.action
                if (intent.action == Settings.ACTION_APN_SETTINGS) {
                    throw ActivityNotFoundException("no apn settings")
                }
            }
        assertTrue(launched)
        assertEquals(
            listOf<String?>(Settings.ACTION_APN_SETTINGS, Settings.ACTION_DATA_ROAMING_SETTINGS),
            attempted,
        )
    }

    @Test
    fun fallsBackToWirelessSettingsWhenApnAndRoamingUnavailable() {
        val attempted = mutableListOf<String?>()
        val launched =
            openApnSettings(context) { intent ->
                attempted += intent.action
                if (intent.action != Settings.ACTION_WIRELESS_SETTINGS) {
                    throw ActivityNotFoundException("unavailable")
                }
            }
        assertTrue(launched)
        assertEquals(
            listOf<String?>(
                Settings.ACTION_APN_SETTINGS,
                Settings.ACTION_DATA_ROAMING_SETTINGS,
                Settings.ACTION_WIRELESS_SETTINGS,
            ),
            attempted,
        )
    }

    @Test
    fun fallsBackOnSecurityExceptionAndReturnsFalseWhenAllFail() {
        val attempted = mutableListOf<String?>()
        val launched =
            openApnSettings(context) { intent ->
                attempted += intent.action
                when (intent.action) {
                    Settings.ACTION_APN_SETTINGS -> throw SecurityException("denied")
                    else -> throw ActivityNotFoundException("missing")
                }
            }
        assertFalse(launched)
        assertEquals(
            listOf<String?>(
                Settings.ACTION_APN_SETTINGS,
                Settings.ACTION_DATA_ROAMING_SETTINGS,
                Settings.ACTION_WIRELESS_SETTINGS,
            ),
            attempted,
        )
    }
}
