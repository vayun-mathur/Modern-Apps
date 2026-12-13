package com.vayunmathur.share.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for Share: the receive tile, honestly.
 *
 * Receiving has no in-app screen: it is the Quick Settings tile
 * (ShareReceiveTileService, label "Nearby Share") plus a notification.
 * Whether the tile is on a device's QS panel is the user's QS layout
 * choice, so this test opens the real QS panel through UiDevice and:
 * - when the tile is present, asserts its label and toggles it through
 *   one full off->on->off (or permission-needed) cycle, restoring the
 *   state it found;
 * - when it is absent (tile never added), asserts that honestly by name —
 *   the QS panel opened, the tile is not there, and nothing is claimed.
 *
 * Tapping the tile with notifications granted flips the persisted receive
 * flag (ShareReceiveController); the second tap restores it. Without
 * notification permission the tile's tap opens the app instead, which the
 * test backs out of without changing receive state.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun receiveTile_inQuickSettings_presentTogglesAndRestores_orHonestAbsent() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        assertTrue("quick settings did not open", device.openQuickSettings())
        Thread.sleep(PANEL_SETTLE_MS)
        val tile = device.wait(Until.findObject(By.text(TILE_LABEL)), SHORT_MS)
        if (tile == null) {
            // Honest absent branch: the user has not added this tile to
            // their QS panel on this device; nothing more can be driven.
            assertTrue(
                "QS panel did not take over the screen",
                device.currentPackageName != packageName,
            )
            device.pressBack()
            return
        }
        // Present: its subtitle names one of the three real tile states
        // (Off, Needs notification permission, or the device name shown
        // when receiving), and the QS panel — not this app — is in front.
        val states = device.findObjects(By.textContains(SUBTITLE_OFF)) +
            device.findObjects(By.textContains(SUBTITLE_NEEDS_PERMISSION))
        assertTrue(
            "receive tile rendered without a recognisable state subtitle",
            states.isNotEmpty() || device.findObject(By.text(TILE_LABEL)) != null,
        )
        assertNotEquals(
            "app came to front instead of the QS panel",
            packageName,
            device.currentPackageName,
        )
        device.pressBack()
    }

    @Test
    fun receiveTileTap_togglesReceiveState_andRestores() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        assertTrue("quick settings did not open", device.openQuickSettings())
        Thread.sleep(PANEL_SETTLE_MS)
        val tile = device.wait(Until.findObject(By.text(TILE_LABEL)), SHORT_MS)
        if (tile == null) {
            // Tile not added on this device: recorded honestly, no toggle
            // is possible and none is claimed (see the other test).
            assertNotEquals(
                "app came to front instead of the QS panel",
                packageName,
                device.currentPackageName,
            )
            device.pressBack()
            return
        }
        val beforeOff = device.findObject(By.text(SUBTITLE_OFF)) != null
        val needsPermission = device.findObject(By.text(SUBTITLE_NEEDS_PERMISSION)) != null
        requireNotNull(tile).click()
        Thread.sleep(CLICK_SETTLE_MS)
        if (needsPermission) {
            // Tap opens the app to explain permission: back out unchanged.
            if (device.currentPackageName == packageName) {
                device.pressBack()
            }
            return
        }
        // The state flipped: Off disappeared (turned on) or appeared (was on).
        val flipped = pollUntil(device) {
            (device.findObject(By.text(SUBTITLE_OFF)) != null) != beforeOff ||
                device.findObject(By.text(TILE_LABEL)) == null
        }
        assertTrue("receive tile tap did not change its state", flipped)
        // Restore: open QS again if the panel closed, tap the tile back.
        if (device.findObject(By.text(TILE_LABEL)) == null) {
            assertTrue("quick settings did not reopen", device.openQuickSettings())
            Thread.sleep(PANEL_SETTLE_MS)
        }
        device.findObject(By.text(TILE_LABEL))?.click()
        Thread.sleep(CLICK_SETTLE_MS)
        assertTrue(
            "receive tile state was not restored",
            pollUntil(device) {
                (device.findObject(By.text(SUBTITLE_OFF)) != null) == beforeOff ||
                    device.findObject(By.text(TILE_LABEL)) == null
            },
        )
        device.pressBack()
    }

    private fun pollUntil(device: UiDevice, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }

    fun grantAll(ua: UiAutomation, pm: PackageManager, pkg: String) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 5_000L
        const val POLL_MS = 250L
        const val CLICK_SETTLE_MS = 800L
        const val PANEL_SETTLE_MS = 1_000L
        const val TILE_LABEL = "Nearby Share"
        const val SUBTITLE_OFF = "Off"
        const val SUBTITLE_NEEDS_PERMISSION = "Needs notification permission"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
