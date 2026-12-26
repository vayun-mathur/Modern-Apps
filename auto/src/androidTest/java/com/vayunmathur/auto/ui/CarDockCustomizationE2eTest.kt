package com.vayunmathur.auto.ui

import android.content.Intent
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.auto.MainActivity
import com.vayunmathur.auto.data.PinnedAppsPrefs
import com.vayunmathur.auto.network.UsbConnector
import com.vayunmathur.auto.platform.CarAppDiscovery
import com.vayunmathur.auto.platform.DeepLinkResolverActivity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E coverage for `PinnedAppsScreen` (car-dock app-list customization, pin/unpin,
 * persistence across cold relaunch, reorder controls, max-5 cap enforcement) and
 * validated entry intents (`DeepLinkResolverActivity`, `MainActivity` USB intents).
 */
@OptIn(androidx.car.app.annotations.ExperimentalCarApi::class)
@RunWith(AndroidJUnit4::class)
class CarDockCustomizationE2eTest {
    @Before
    fun setUp() {
        AutoE2eHarness.resetAppState()
    }

    @After
    fun tearDown() {
        AutoE2eHarness.resetAppState()
    }

    @Test
    fun carDock_pinPersistAcrossRelaunchReorderControlsAndUnpin() {
        val ctx = AutoE2eHarness.targetContext()
        val device = AutoE2eHarness.launchHome()

        // Home entry card advertises the 5-app cap.
        AutoE2eHarness.assertRowContains(device, "Car dock", "Pin up to 5 apps to the car dock", maxSwipes = 2)
        AutoE2eHarness.openCarDock(device)
        AutoE2eHarness.waitText(device, "Pin up to 5 apps to the car dock")
        AutoE2eHarness.waitTextContains(device, "Phone")

        // Initially unpinned: no Pinned rank and no Move up/down controls for Phone.
        assertNull("fresh dock must not have Pinned 1", device.findObject(By.textContains("Pinned 1")))
        assertNull("unpinned row must not show Move Phone up", device.findObject(By.desc("Move Phone up")))
        assertNull("unpinned row must not show Move Phone down", device.findObject(By.desc("Move Phone down")))

        // Pin Phone -> Pinned 1 appears with disabled Move up / Move down controls.
        AutoE2eHarness.clickTextContains(device, "Phone")
        AutoE2eHarness.waitTextContains(device, "Pinned 1")
        val moveUp = AutoE2eHarness.waitDesc(device, "Move Phone up")
        val moveDown = AutoE2eHarness.waitDesc(device, "Move Phone down")
        assertFalse("only pinned item cannot move up", AutoE2eHarness.isActionEnabled(moveUp))
        assertFalse("only pinned item cannot move down", AutoE2eHarness.isActionEnabled(moveDown))
        assertEquals(listOf(CarAppDiscovery.BUILT_IN_PHONE_ID), PinnedAppsPrefs.pinnedNow(ctx))

        // Cold activity relaunch preserves the pinned dock rank.
        AutoE2eHarness.relaunchHome()
        AutoE2eHarness.openCarDock(device)
        AutoE2eHarness.waitTextContains(device, "Pinned 1")
        assertNotNull(device.findObject(By.desc("Move Phone up")))

        // Unpin Phone -> Pinned 1 and reorder controls disappear and DataStore empties.
        AutoE2eHarness.clickTextContains(device, "Phone")
        AutoE2eHarness.waitGoneTextContains(device, "Pinned 1")
        assertNull("unpinned row must hide Move Phone up", device.findObject(By.desc("Move Phone up")))
        assertTrue("unpinning must clear PinnedAppsPrefs", PinnedAppsPrefs.pinnedNow(ctx).isEmpty())

        // Navigate back via top-bar Back button.
        AutoE2eHarness.navigateUp(device)
        AutoE2eHarness.waitText(device, "Connection")
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun carDock_reorderAndMaxCapEnforcement() {
        val ctx = AutoE2eHarness.targetContext()
        val discovered = CarAppDiscovery.queryAll(ctx)
        assertTrue("CarAppDiscovery.queryAll must always include built-in Phone", discovered.isNotEmpty())

        // Verify atomic cap, deduplication, and moveBy in PinnedAppsPrefs alongside live UI sync.
        runBlocking {
            assertTrue(PinnedAppsPrefs.pin(ctx, CarAppDiscovery.BUILT_IN_PHONE_ID))
            assertTrue(PinnedAppsPrefs.pin(ctx, "com.example.a/.A"))
            assertTrue(PinnedAppsPrefs.pin(ctx, "com.example.b/.B"))
            assertTrue(PinnedAppsPrefs.pin(ctx, "com.example.c/.C"))
            assertTrue(PinnedAppsPrefs.pin(ctx, "com.example.d/.D"))
            // 6th distinct app is rejected at MAX_PINNED = 5.
            assertFalse(PinnedAppsPrefs.pin(ctx, "com.example.overflow/.Overflow"))
            assertEquals(PinnedAppsPrefs.MAX_PINNED, PinnedAppsPrefs.pinnedNow(ctx).size)
            PinnedAppsPrefs.moveBy(ctx, "com.example.a/.A", -1)
            assertEquals("com.example.a/.A", PinnedAppsPrefs.pinnedNow(ctx).first())
        }

        // Launch Car dock: stale/uninstalled fake ids are intersected out while built-in Phone renders pinned.
        val device = AutoE2eHarness.launchHome()
        AutoE2eHarness.openCarDock(device)
        AutoE2eHarness.waitTextContains(device, "Phone")
        AutoE2eHarness.waitTextContains(device, "Pinned")

        // When >= 2 real car apps exist on the device, drive live UI pin + reorder up/down.
        if (discovered.size >= 2) {
            runBlocking { PinnedAppsPrefs.setPinned(ctx, emptyList()) }
            AutoE2eHarness.relaunchHome()
            AutoE2eHarness.openCarDock(device)
            val firstLabel = discovered[0].label.toString()
            val secondLabel = discovered[1].label.toString()
            AutoE2eHarness.clickTextContains(device, firstLabel)
            AutoE2eHarness.waitTextContains(device, "Pinned 1")
            AutoE2eHarness.clickTextContains(device, secondLabel)
            AutoE2eHarness.waitTextContains(device, "Pinned 2")
            // Move the second pinned app up into slot 1, then back down.
            val upSecond = AutoE2eHarness.waitDesc(device, "Move $secondLabel up")
            assertTrue("second pinned row must be able to move up", AutoE2eHarness.isActionEnabled(upSecond))
            AutoE2eHarness.tapObject(device, upSecond)
            assertEquals(discovered[1].id, PinnedAppsPrefs.pinnedNow(ctx).firstOrNull())
            val downSecond = AutoE2eHarness.waitDesc(device, "Move $secondLabel down")
            assertTrue("promoted row must be able to move down", AutoE2eHarness.isActionEnabled(downSecond))
            AutoE2eHarness.tapObject(device, downSecond)
            assertEquals(discovered[0].id, PinnedAppsPrefs.pinnedNow(ctx).firstOrNull())
        }
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun entryIntents_deepLinksAndUsbActions_handledSafelyWithoutCrash() {
        val ctx = AutoE2eHarness.targetContext()
        val device = AutoE2eHarness.launchHome()

        // Valid browsable maauto:// deep links finish cleanly without crashing.
        for (uri in listOf("maauto://pair", "maauto://status")) {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(uri))
                    .setClass(ctx, DeepLinkResolverActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            SystemClock.sleep(300)
        }

        // Rejected/malformed deep link is ignored fail-closed.
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/../forbidden"))
                .setClass(ctx, DeepLinkResolverActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        SystemClock.sleep(300)

        // MainActivity USB detach & force-start (no accessory attached) intents remain safe.
        ctx.startActivity(
            Intent(ctx, MainActivity::class.java)
                .setAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        SystemClock.sleep(300)
        ctx.startActivity(
            Intent(ctx, MainActivity::class.java)
                .setAction(UsbConnector.ACTION_USB_ACCESSORY_FORCE_START)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        AutoE2eHarness.waitText(device, "Connection")
        assertEquals(AutoE2eHarness.packageName(), device.currentPackageName)
    }
}
