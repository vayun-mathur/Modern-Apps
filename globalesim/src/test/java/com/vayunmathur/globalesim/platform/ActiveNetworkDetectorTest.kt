package com.vayunmathur.globalesim.platform

import android.Manifest
import android.app.Application
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowSubscriptionManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Robolectric unit tests for [ActiveNetworkDetector] zero-permission and READ_PHONE_STATE flows. */
@RunWith(RobolectricTestRunner::class)
class ActiveNetworkDetectorTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun detectsDefaultDataSimWithoutReadPhoneStatePermission() {
        val telephony = app.getSystemService(TelephonyManager::class.java)
        val shadowTelephony = Shadows.shadowOf(telephony)
        shadowTelephony.setNetworkCountryIso("us")
        shadowTelephony.setNetworkOperatorName("T-Mobile US 5G")
        shadowTelephony.setNetworkOperator("310260")

        val info = ActiveNetworkDetector(app, localeCountryProvider = { "DE" }).detect()

        assertEquals("US", info.countryIso)
        assertEquals("T-Mobile US 5G", info.operatorName)
        assertEquals("310260", info.mccMnc)
        assertFalse(info.hasPhoneStatePermission)
        assertFalse(info.isExactEsimMatch)
        assertEquals("DE", info.fallbackCountryIso)
    }

    @Test
    fun handlesWifiOnlyOrEmptyTelephonyGracefully() {
        val telephony = app.getSystemService(TelephonyManager::class.java)
        val shadowTelephony = Shadows.shadowOf(telephony)
        shadowTelephony.setNetworkCountryIso("")
        shadowTelephony.setNetworkOperatorName("")
        shadowTelephony.setNetworkOperator("")

        val info = ActiveNetworkDetector(app, localeCountryProvider = { "ae" }).detect()

        assertNull(info.countryIso)
        assertNull(info.operatorName)
        assertNull(info.mccMnc)
        assertEquals("AE", info.fallbackCountryIso)
    }

    @Test
    fun matchesProvisionedIccidSubscriptionWhenReadPhoneStateIsGranted() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_PHONE_STATE)
        val telephony = app.getSystemService(TelephonyManager::class.java)
        val shadowTelephony = Shadows.shadowOf(telephony)
        shadowTelephony.setNetworkCountryIso("gb")
        shadowTelephony.setNetworkOperatorName("Vodafone UK")
        shadowTelephony.setNetworkOperator("23415")

        val subManager = app.getSystemService(SubscriptionManager::class.java)
        val shadowSub = Shadows.shadowOf(subManager)
        val primaryPhysical: SubscriptionInfo =
            ShadowSubscriptionManager.SubscriptionInfoBuilder
                .newBuilder()
                .setId(1)
                .setIccId("8944110000000000001")
                .setCountryIso("gb")
                .setCarrierName("Vodafone UK")
                .buildSubscriptionInfo()
        val secondaryEsim: SubscriptionInfo =
            ShadowSubscriptionManager.SubscriptionInfoBuilder
                .newBuilder()
                .setId(2)
                .setIccId("8999201200000000009")
                .setCountryIso("jp")
                .setCarrierName("KDDI")
                .buildSubscriptionInfo()
        shadowSub.setActiveSubscriptionInfos(primaryPhysical, secondaryEsim)

        val info =
            ActiveNetworkDetector(app, localeCountryProvider = { "US" })
                .detect(provisionedIccid = "8999201200000000009")

        assertTrue(info.hasPhoneStatePermission)
        assertTrue(info.isMultiSim)
        assertTrue(info.isExactEsimMatch)
        assertEquals("GB", info.countryIso)
        assertEquals("Vodafone UK", info.operatorName)
    }
}
