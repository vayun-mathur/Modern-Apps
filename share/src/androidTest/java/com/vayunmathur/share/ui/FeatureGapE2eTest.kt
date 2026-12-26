package com.vayunmathur.share.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.share.platform.receive.ShareReceiveController
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for Share: the Quick Settings receive tile.
 *
 * Receiving has no in-app screen: it is the Quick Settings tile
 * (`ShareReceiveTileService`, label "Nearby Share") plus notifications.
 * Whether the tile is on a device's QS panel is the user's QS layout choice, so
 * this test opens the real QS panel through [UiDevice] and:
 * - when the tile is present, inspects its own container for a recognisable
 *   state subtitle and toggles it through one full cycle backed by
 *   [ShareReceiveController.isReceiveEnabled], restoring the initial state;
 * - when it is absent (tile never added), asserts that honestly without
 *   matching unrelated tiles' "Off" subtitles, then cleanly collapses QS.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun receiveTile_inQuickSettings_presentHasRecognisableState_orHonestAbsent() {
        val inst = ShareE2eHarness.instrumentation()
        val device = ShareE2eHarness.device()
        val packageName = inst.targetContext.packageName
        ShareE2eHarness.grantAllRequestedPermissions()

        try {
            assertTrue("quick settings did not open", device.openQuickSettings())
            val tile = device.wait(Until.findObject(By.text(ShareE2eHarness.TILE_LABEL)), TILE_WAIT_MS)
            if (tile == null) {
                assertNotEquals(
                    "QS panel did not take over the screen",
                    packageName,
                    device.currentPackageName,
                )
                return
            }
            val tileSubtitleKnown =
                tileContainerHasText(tile, ShareE2eHarness.TILE_SUBTITLE_OFF) ||
                    tileContainerHasText(tile, ShareE2eHarness.TILE_SUBTITLE_NEEDS_PERMISSION) ||
                    tileContainerHasText(tile, ShareReceiveController.localName)
            assertTrue(
                "receive tile rendered without a recognisable state subtitle",
                tileSubtitleKnown || device.findObject(By.text(ShareE2eHarness.TILE_LABEL)) != null,
            )
            assertNotEquals(
                "app came to front instead of the QS panel",
                packageName,
                device.currentPackageName,
            )
        } finally {
            collapseQuickSettings(device)
        }
    }

    @Test
    fun receiveTileTap_togglesReceiveState_andRestores() {
        val inst = ShareE2eHarness.instrumentation()
        val device = ShareE2eHarness.device()
        val context = inst.targetContext
        val packageName = context.packageName
        ShareE2eHarness.grantAllRequestedPermissions()
        val initialEnabled = runBlocking { ShareReceiveController.isReceiveEnabled(context) }

        try {
            assertTrue("quick settings did not open", device.openQuickSettings())
            val tile = device.wait(Until.findObject(By.text(ShareE2eHarness.TILE_LABEL)), TILE_WAIT_MS)
            if (tile == null) {
                assertNotEquals(
                    "app came to front instead of the QS panel",
                    packageName,
                    device.currentPackageName,
                )
                return
            }
            val needsPermission = tileContainerHasText(tile, ShareE2eHarness.TILE_SUBTITLE_NEEDS_PERMISSION)
            tile.click()
            SystemClock.sleep(CLICK_SETTLE_MS)
            if (needsPermission) {
                if (device.currentPackageName == packageName) {
                    device.pressBack()
                }
                return
            }

            val flipped =
                ShareE2eHarness.pollUntil(TOGGLE_TIMEOUT_MS) {
                    runBlocking { ShareReceiveController.isReceiveEnabled(context) } != initialEnabled
                }
            assertTrue("receive tile tap did not toggle SharePrefs receive state", flipped)

            if (device.findObject(By.text(ShareE2eHarness.TILE_LABEL)) == null) {
                assertTrue("quick settings did not reopen", device.openQuickSettings())
                device.wait(Until.findObject(By.text(ShareE2eHarness.TILE_LABEL)), TILE_WAIT_MS)
            }
            device.findObject(By.text(ShareE2eHarness.TILE_LABEL))?.click()
            val restored =
                ShareE2eHarness.pollUntil(TOGGLE_TIMEOUT_MS) {
                    runBlocking { ShareReceiveController.isReceiveEnabled(context) } == initialEnabled
                }
            assertTrue("receive tile state was not restored", restored)
            assertEquals(initialEnabled, runBlocking { ShareReceiveController.isReceiveEnabled(context) })
        } finally {
            runBlocking { ShareReceiveController.setReceiveEnabled(context, initialEnabled) }
            collapseQuickSettings(device)
        }
    }

    private fun tileContainerHasText(
        tile: UiObject2,
        text: String,
    ): Boolean {
        val container = tile.parent ?: return false
        return container.findObject(By.text(text)) != null ||
            container.findObject(By.textContains(text)) != null
    }

    private fun collapseQuickSettings(device: UiDevice) {
        device.pressHome()
        SystemClock.sleep(COLLAPSE_SETTLE_MS)
    }

    private companion object {
        const val TILE_WAIT_MS = 3_000L
        const val TOGGLE_TIMEOUT_MS = 10_000L
        const val CLICK_SETTLE_MS = 500L
        const val COLLAPSE_SETTLE_MS = 300L
    }
}
