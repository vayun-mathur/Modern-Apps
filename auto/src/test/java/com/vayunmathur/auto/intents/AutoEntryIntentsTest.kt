package com.vayunmathur.auto.intents

import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import com.vayunmathur.auto.network.UsbConnector
import com.vayunmathur.auto.platform.CarChimeraService
import com.vayunmathur.auto.platform.CarStartupService
import com.vayunmathur.auto.platform.WirelessStartupReceiver
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Unit tests for [AutoEntryIntents] exported IPC and car-host launch contracts. */
@RunWith(RobolectricTestRunner::class)
class AutoEntryIntentsTest {
    @Test
    fun `boot broadcast contract accepts boot and package replace only`() {
        assertTrue(AutoEntryIntents.isValidBootBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED)))
        assertTrue(AutoEntryIntents.isValidBootBroadcast(Intent(Intent.ACTION_MY_PACKAGE_REPLACED)))
        assertFalse(AutoEntryIntents.isValidBootBroadcast(Intent("com.example.SPOOF")))
        assertFalse(AutoEntryIntents.isValidBootBroadcast(null))
    }

    @Test
    fun `startup chain and chimera contracts validate exact actions`() {
        assertEquals(
            AutoEntryIntents.StartupCommand.BT_START,
            AutoEntryIntents.parseStartupCommand(Intent(CarStartupService.ACTION_BT_START)),
        )
        assertEquals(
            AutoEntryIntents.StartupCommand.START_USB_PROJECTION,
            AutoEntryIntents.parseStartupCommand(Intent(CarStartupService.ACTION_START_USB_PROJECTION)),
        )
        assertEquals(
            AutoEntryIntents.StartupCommand.CAR_STARTUP_NOTIFICATION,
            AutoEntryIntents.parseStartupCommand(Intent(CarStartupService.ACTION_CAR_STARTUP_NOTIFICATION)),
        )
        assertNull(AutoEntryIntents.parseStartupCommand(Intent("com.example.OTHER")))
        assertTrue(AutoEntryIntents.isValidChimeraStart(Intent(CarChimeraService.ACTION_START)))
        assertFalse(AutoEntryIntents.isValidChimeraStart(Intent(Intent.ACTION_VIEW)))
        assertTrue(
            AutoEntryIntents.isValidWirelessStartupBroadcast(
                Intent(WirelessStartupReceiver.ACTION_WIRELESS_STARTUP),
            ),
        )
        assertFalse(AutoEntryIntents.isValidWirelessStartupBroadcast(Intent(Intent.ACTION_MAIN)))
    }

    @Test
    fun `deep link contract validates maauto hosts and rejects unknown schemes or traversal`() {
        assertEquals(
            AutoEntryIntents.DeepLinkRoute.StartupChain(CarStartupService.ACTION_BT_START),
            AutoEntryIntents.parseDeepLink(Intent(WirelessStartupReceiver.ACTION_WIRELESS_STARTUP)),
        )
        assertEquals(
            AutoEntryIntents.DeepLinkRoute.OpenListener("pair"),
            AutoEntryIntents.parseDeepLink(Intent(Intent.ACTION_VIEW, Uri.parse("maauto://pair"))),
        )
        assertEquals(
            AutoEntryIntents.DeepLinkRoute.Rejected,
            AutoEntryIntents.parseDeepLink(Intent(Intent.ACTION_VIEW, Uri.parse("https://evil.example/pair"))),
        )
        assertEquals(
            AutoEntryIntents.DeepLinkRoute.Rejected,
            AutoEntryIntents.parseDeepLink(Intent(Intent.ACTION_VIEW, Uri.parse("maauto://unknown"))),
        )
        assertEquals(
            AutoEntryIntents.DeepLinkRoute.Rejected,
            AutoEntryIntents.parseDeepLink(Intent(Intent.ACTION_VIEW, Uri.parse("maauto://pair/../secret"))),
        )
        assertEquals(
            AutoEntryIntents.DeepLinkRoute.Rejected,
            AutoEntryIntents.parseDeepLink(Intent("com.example.UNEXPECTED")),
        )
    }

    @Test
    fun `bluetooth address sanitizer canonicalizes valid MACs and rejects garbage`() {
        assertEquals("AA:BB:CC:DD:EE:FF", AutoEntryIntents.sanitizeBluetoothAddress(" aa:bb:cc:dd:ee:ff "))
        assertNull(AutoEntryIntents.sanitizeBluetoothAddress("not-a-mac"))
        assertNull(AutoEntryIntents.sanitizeBluetoothAddress("AA:BB:CC:DD:EE"))
        assertNull(AutoEntryIntents.sanitizeBluetoothAddress(null))
    }

    @Test
    fun `car host launch contract blocks self-targeting, file URIs, and strips grant flags`() {
        val hostPkg = "com.vayunmathur.auto"
        val selfTarget = Intent().setComponent(ComponentName(hostPkg, "$hostPkg.platform.CarStartupService"))
        assertNull(AutoEntryIntents.sanitizeCarHostLaunch(selfTarget, hostPkg))

        val fileUri = Intent(Intent.ACTION_VIEW, Uri.parse("file:///data/data/$hostPkg/shared_prefs/x.xml"))
        assertNull(AutoEntryIntents.sanitizeCarHostLaunch(fileUri, hostPkg))

        val ownContent = Intent(Intent.ACTION_VIEW, Uri.parse("content://$hostPkg.fileprovider/secret"))
        assertNull(AutoEntryIntents.sanitizeCarHostLaunch(ownContent, hostPkg))

        val badClip =
            Intent(Intent.ACTION_SEND).apply {
                clipData = ClipData.newRawUri("f", Uri.parse("file:///etc/hosts"))
            }
        assertNull(AutoEntryIntents.sanitizeCarHostLaunch(badClip, hostPkg))

        val ok =
            Intent(Intent.ACTION_DIAL, Uri.parse("tel:5551234")).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
        val sanitized = AutoEntryIntents.sanitizeCarHostLaunch(ok, hostPkg)
        assertNotNull(sanitized)
        assertTrue((sanitized.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        assertEquals(0, sanitized.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertEquals(0, sanitized.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    @Test
    fun `main intent parser handles force start and falls back cleanly on missing accessory`() {
        assertEquals(
            AutoEntryIntents.MainAction.UsbForceStart,
            AutoEntryIntents.parseMainIntent(Intent(UsbConnector.ACTION_USB_ACCESSORY_FORCE_START)),
        )
        assertEquals(
            AutoEntryIntents.MainAction.Open,
            AutoEntryIntents.parseMainIntent(Intent(android.hardware.usb.UsbManager.ACTION_USB_ACCESSORY_ATTACHED)),
        )
    }
}
