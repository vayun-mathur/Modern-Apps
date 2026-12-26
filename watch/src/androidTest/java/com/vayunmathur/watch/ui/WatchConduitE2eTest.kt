package com.vayunmathur.watch.ui

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitRuntime
import com.vayunmathur.library.wearlink.conduit.ConduitSnapshot
import com.vayunmathur.watch.service.ConduitService
import com.vayunmathur.watch.service.MediaSessionBridge
import com.vayunmathur.watch.service.WatchFacesBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Watch (phone) end-to-end tests on real [com.vayunmathur.watch.MainActivity]:
 * conduit status, full route navigation (`Status` <-> `Faces`, `Status` <->
 * `Media`), live [ConduitRuntime] snapshot transitions, the watch-face
 * catalogue, and face push/select/picker actions under the
 * `WATCH_PAIR_REQUIRED` contract.
 *
 * Uses [WatchE2eHarness] to grant all runtime and special permissions (Overlay
 * + NotificationListener) and mark setup complete so `Route.Loading` resolves
 * deterministically to `Route.Status` on headless `Medium_Phone`.
 */
@RunWith(AndroidJUnit4::class)
class WatchConduitE2eTest {
    @Test
    fun launch_showsConduitStatus() {
        val device = WatchE2eHarness.launchMainActivity(setupComplete = true)
        assertTrue(
            "conduit status never showed a link state",
            WatchE2eHarness.pollUntil {
                device.findObjects(By.textStartsWith(WatchE2eHarness.LINK_PREFIX)).isNotEmpty()
            },
        )
        WatchE2eHarness.waitText(device, WatchE2eHarness.REGISTERED_APPS)
        assertTrue(
            "cached items counter missing from conduit status",
            WatchE2eHarness.pollUntil {
                device.findObjects(By.textStartsWith(WatchE2eHarness.CACHED_ITEMS_PREFIX)).isNotEmpty()
            },
        )
        WatchE2eHarness.waitText(device, WatchE2eHarness.MEDIA_CONTROLS)
        WatchE2eHarness.waitText(device, WatchE2eHarness.WATCH_FACES)
        assertEquals(WatchE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun status_navigatesToFacesAndBack_andToMediaAndBack() {
        val device = WatchE2eHarness.launchMainActivity(setupComplete = true)

        // Status -> Faces -> Back arrow -> Status
        WatchE2eHarness.clickText(device, WatchE2eHarness.WATCH_FACES)
        WatchE2eHarness.waitText(device, WatchE2eHarness.FACE_OPEN_PICKER)
        WatchE2eHarness.waitDesc(device, WatchE2eHarness.BACK_DESC)
        WatchE2eHarness.clickDesc(device, WatchE2eHarness.BACK_DESC)
        WatchE2eHarness.waitText(device, WatchE2eHarness.REGISTERED_APPS)

        // Status -> Media -> system Back -> Status
        WatchE2eHarness.clickText(device, WatchE2eHarness.MEDIA_CONTROLS)
        WatchE2eHarness.waitText(device, WatchE2eHarness.MEDIA_CONTROLS)
        WatchE2eHarness.waitDesc(device, WatchE2eHarness.BACK_DESC)
        device.pressBack()
        WatchE2eHarness.waitText(device, WatchE2eHarness.REGISTERED_APPS)
        assertEquals(WatchE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun facesCatalogue_showsWatchFacesOrHonestEmptyPlusPushList() {
        val device = WatchE2eHarness.launchMainActivity(setupComplete = true)
        WatchE2eHarness.clickText(device, WatchE2eHarness.WATCH_FACES)
        WatchE2eHarness.waitText(device, WatchE2eHarness.FACE_OPEN_PICKER)

        // Catalogue half: real faces from the watch, or the honest empty line
        // when no watch has synced a catalogue yet.
        assertTrue(
            "faces catalogue showed neither faces nor its honest empty state",
            WatchE2eHarness.pollUntil {
                device.findObject(By.text(WatchE2eHarness.FACES_NONE)) != null ||
                    device.findObjects(By.descStartsWith(WatchE2eHarness.SELECT_PREFIX)).isNotEmpty()
            },
        )
        // Push half: the bundled add-a-face section always renders below.
        val addHeader = WatchE2eHarness.scrollToObject(device, By.text(WatchE2eHarness.ADD_FACE_HEADER))
        assertNotNull("push-face header (Add watch face) never rendered", addHeader)
        val addAction = WatchE2eHarness.scrollToObject(device, By.descStartsWith(WatchE2eHarness.ADD_PREFIX))
        assertNotNull("no push-face action rendered in the catalogue", addAction)
        assertEquals(WatchE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun pushAndSelectFace_watchPairRequired_pendingOrUnavailableState() {
        val device = WatchE2eHarness.launchMainActivity(setupComplete = true)
        WatchE2eHarness.clickText(device, WatchE2eHarness.WATCH_FACES)
        val openPicker = WatchE2eHarness.waitText(device, WatchE2eHarness.FACE_OPEN_PICKER)
        val pickerButton =
            device.findObject(By.clickable(true).hasDescendant(By.text(WatchE2eHarness.FACE_OPEN_PICKER)))
                ?: openPicker

        val addAction = WatchE2eHarness.scrollToObject(device, By.descStartsWith(WatchE2eHarness.ADD_PREFIX))
        assertNotNull("no push-face action rendered in the catalogue", addAction)
        val action = requireNotNull(addAction)
        if (action.isEnabled) {
            // A watch is connected: the tap really sends, and the messenger
            // confirms or reports send failure.
            action.click()
            assertTrue(
                "push request showed neither its pending nor its failure state",
                WatchE2eHarness.pollUntil {
                    device.findObject(By.text(WatchE2eHarness.PUSH_SENT)) != null ||
                        device.findObject(By.text(WatchE2eHarness.CONFIRM_ON_WATCH)) != null ||
                        device.findObject(By.text(WatchE2eHarness.SEND_FAILED)) != null ||
                        device.findObject(By.text(WatchE2eHarness.NOT_CONNECTED)) != null
                },
            )
        } else {
            // WATCH_PAIR_REQUIRED (explicit): no paired watch, so the app
            // shows the disconnected banner and honestly disables picker/push/select.
            assertFalse("push action must stay disabled without a connected watch", action.isEnabled)
            val banner = WatchE2eHarness.scrollUpToObject(device, By.text(WatchE2eHarness.NOT_CONNECTED))
            assertNotNull("disconnected banner missing when watch is unpaired", banner)
            assertFalse("open face picker must stay disabled while disconnected", pickerButton.isEnabled)
            val selectAction = device.findObject(By.descStartsWith(WatchE2eHarness.SELECT_PREFIX))
            if (selectAction != null) {
                assertFalse("select action must stay disabled without a connected watch", selectAction.isEnabled)
            }
        }
        assertEquals(WatchE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun status_liveConduitRuntimeUpdate_rendersPairedFailedAndPermissionMissingStates() {
        val originalSnapshot = ConduitRuntime.state.value
        try {
            val device = WatchE2eHarness.launchMainActivity(setupComplete = true)
            // Unbind bridges and stop ConduitService so its background dial loop cannot overwrite injected snapshots.
            MediaSessionBridge.stop()
            WatchFacesBridge.stop()
            WatchE2eHarness.targetContext.stopService(
                Intent(WatchE2eHarness.targetContext, ConduitService::class.java),
            )
            Thread.sleep(WatchE2eHarness.CLICK_SETTLE_MS)

            // Paired / connected snapshot with registered apps and traffic counters.
            ConduitRuntime.update(WatchE2eHarness.SAMPLE_PAIRED_SNAPSHOT)
            WatchE2eHarness.waitText(device, "Link: Connected")
            WatchE2eHarness.waitText(device, "Watch: Pixel Watch")
            WatchE2eHarness.waitText(device, "clock")
            WatchE2eHarness.waitText(device, "notes")
            WatchE2eHarness.waitText(device, "Cached items: 3")
            val traffic =
                WatchE2eHarness.scrollToObject(
                    device,
                    By.text("Msgs 12↑ 8↓ · Data 4↑ 6↓ · Streams 1↑ 2↓"),
                )
            assertNotNull("per-app traffic counter card did not render", traffic)

            // Failed snapshot with diagnostic reason.
            ConduitRuntime.update(
                ConduitSnapshot(
                    linkState = ConduitProtocol.STATUS_FAILED,
                    reason = "RFCOMM handshake timed out",
                    registeredApps = emptySet(),
                    cachedDataItems = 0,
                ),
            )
            assertNotNull(
                "failed link state did not render",
                WatchE2eHarness.scrollUpToObject(device, By.text("Link: Failed")),
            )
            WatchE2eHarness.waitText(device, "RFCOMM handshake timed out")
            WatchE2eHarness.waitText(device, WatchE2eHarness.NO_APPS)

            // Permission-missing snapshot shows Allow Bluetooth button.
            ConduitRuntime.update(
                ConduitSnapshot(
                    linkState = ConduitProtocol.STATUS_PERMISSION_MISSING,
                    registeredApps = emptySet(),
                    cachedDataItems = 0,
                ),
            )
            WatchE2eHarness.waitText(device, "Link: Bluetooth permission needed")
            assertNotNull(
                "Allow Bluetooth button missing on STATUS_PERMISSION_MISSING",
                device.wait(Until.findObject(By.text(WatchE2eHarness.GRANT_BLUETOOTH)), WatchE2eHarness.TIMEOUT_MS),
            )
            assertEquals(WatchE2eHarness.packageName, device.currentPackageName)
        } finally {
            ConduitRuntime.update(originalSnapshot)
        }
    }
}
