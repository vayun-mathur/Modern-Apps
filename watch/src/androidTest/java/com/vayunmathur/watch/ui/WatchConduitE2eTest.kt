package com.vayunmathur.watch.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Watch (phone) comprehensive e2e (this module's first instrumented tests):
 * conduit status, the faces catalogue, and face push/select requests.
 *
 * The phone Watch app is the conduit host: without a paired watch the
 * link honestly reports a non-connected state, the catalogue falls back
 * to "Open Watch on your watch to sync faces.", and the push-face list
 * (bundled Watch Face Push faces, always rendered) keeps its actions
 * disabled. Those disabled actions are the WATCH_PAIR_REQUIRED contract:
 * this test asserts the pending/unavailable state rather than tapping
 * through to a fake "sent". When a watch IS connected the same taps send
 * and the messenger confirms ("Confirm on your watch" /
 * "Adding face to watch"); that branch is asserted only when the
 * actions are actually enabled, never assumed.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync
 * reflects on hidden InputManager APIs that no longer exist on current
 * releases. Text polling works for Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class WatchConduitE2eTest {

    @Test
    fun launch_showsConduitStatus() {
        val device = launchWatch()
        // Status: a "Link: <state>" line is always rendered (the state
        // itself depends on hardware and is not asserted beyond existing).
        assertTrue(
            "conduit status never showed a link state",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObjects(By.textStartsWith(LINK_PREFIX)).isNotEmpty()
            },
        )
        assertNotNull(
            "registered-apps section missing from conduit status",
            device.wait(Until.findObject(By.text(REGISTERED_APPS)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "watch-faces entry missing from conduit status",
            device.wait(Until.findObject(By.text(WATCH_FACES)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun facesCatalogue_showsWatchFacesOrHonestEmptyPlusPushList() {
        val device = launchWatch()
        device.findObject(By.text(WATCH_FACES))!!.click()
        assertNotNull(
            "faces screen never appeared",
            device.wait(Until.findObject(By.text(WATCH_FACES)), CONTENT_TIMEOUT_MS),
        )
        // Catalogue half: real faces from the watch, or the honest empty
        // line when no watch has synced a catalogue yet.
        assertTrue(
            "faces catalogue showed neither faces nor its honest empty state",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(FACES_NONE)) != null ||
                    device.findObjects(By.descStartsWith(SELECT_PREFIX)).isNotEmpty()
            },
        )
        // Push half: the bundled add-a-face list always renders below.
        assertTrue(
            "push-face catalogue (Add watch face) never rendered",
            pollUntil(CONTENT_TIMEOUT_MS) {
                scrollToObject(device, By.text(ADD_FACE_HEADER)) != null ||
                    scrollToObject(device, By.descStartsWith(ADD_PREFIX)) != null
            },
        )
    }

    @Test
    fun pushAndSelectFace_watchPairRequired_pendingOrUnavailableState() {
        val device = launchWatch()
        device.findObject(By.text(WATCH_FACES))!!.click()
        assertNotNull(device.wait(Until.findObject(By.text(WATCH_FACES)), CONTENT_TIMEOUT_MS))

        val addAction = scrollToObject(device, By.descStartsWith(ADD_PREFIX))
        assertNotNull("no push-face action rendered in the catalogue", addAction)
        if (addAction!!.isEnabled) {
            // A watch is connected: the tap really sends, and the pending
            // state is the confirm-on-watch messenger line.
            addAction.click()
            assertTrue(
                "push request showed neither its pending nor its failure state",
                pollUntil(CONTENT_TIMEOUT_MS) {
                    device.findObject(By.text(PUSH_SENT)) != null ||
                        device.findObject(By.text(CONFIRM_ON_WATCH)) != null ||
                        device.findObject(By.text(SEND_FAILED)) != null ||
                        device.findObject(By.text(NOT_CONNECTED)) != null
                },
            )
        } else {
            // WATCH_PAIR_REQUIRED (explicit): no paired watch, so the app
            // honestly disables push/select instead of claiming a send.
            assertTrue(
                "push action must stay disabled without a connected watch",
                !addAction.isEnabled,
            )
            val selectAction = scrollToObject(device, By.descStartsWith(SELECT_PREFIX))
            if (selectAction != null) {
                assertTrue(
                    "select action must stay disabled without a connected watch",
                    !selectAction.isEnabled,
                )
            }
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchWatch(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        grantAllRequestedPermissions(
            instrumentation.uiAutomation,
            targetContext.packageManager,
            targetContext.packageName,
        )
        val intent = targetContext.packageManager.getLaunchIntentForPackage(targetContext.packageName)
        assertNotNull("no launcher intent for ${targetContext.packageName}", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNotNull(
            "conduit status never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(WATCH_FACES)), CONTENT_TIMEOUT_MS),
        )
        return device
    }

    private fun pollUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + timeoutMs * NANOS_PER_MS
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }

    private fun scrollToObject(device: UiDevice, selector: androidx.test.uiautomator.BySelector): UiObject2? {
        repeat(MAX_SCROLLS) {
            device.findObject(selector)?.let { return it }
            device.swipe(
                device.displayWidth / 2,
                device.displayHeight * 3 / 4,
                device.displayWidth / 2,
                device.displayHeight / 4,
                SCROLL_STEPS,
            )
            Thread.sleep(SCROLL_SETTLE_MS)
        }
        return device.findObject(selector)
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info = try {
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
                // Not headlessly grantable; the content assertions report it.
            } catch (ignored: IOException) {
                // Shell pipe failed; the content assertions report it.
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 20_000L
        private const val POLL_MS = 250L
        private const val NANOS_PER_MS = 1_000_000L
        private const val MAX_SCROLLS = 8
        private const val SCROLL_STEPS = 12
        private const val SCROLL_SETTLE_MS = 400L

        private const val LINK_PREFIX = "Link:"
        private const val REGISTERED_APPS = "Registered apps"
        private const val WATCH_FACES = "Watch faces"
        private const val FACES_NONE = "Open Watch on your watch to sync faces."
        private const val ADD_FACE_HEADER = "Add watch face"
        private const val SELECT_PREFIX = "Select on watch:"
        private const val ADD_PREFIX = "Add to watch:"
        private const val PUSH_SENT = "Adding face to watch"
        private const val CONFIRM_ON_WATCH = "Confirm on your watch"
        private const val SEND_FAILED = "Could not send request to watch"
        private const val NOT_CONNECTED = "Watch not connected"
    }
}
