package com.vayunmathur.watch.wear.ui

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Watch (wear) comprehensive e2e: conduit status and the face catalogue,
 * driven with UiAutomator like every other on-device test in this repo.
 *
 * This app needs a watch emulator (or a real watch): it declares
 * android.hardware.type.watch required, so it only installs there.
 * The face list is enumerated locally from installed watch-face
 * WallpaperServices (this app itself ships 34), so the catalogue is
 * real on an emulator with no phone paired. Selecting a face can only
 * open the system picker (FacePickerOpener: the stock sysui all-faces
 * picker, with the in-app list as fallback) — no third-party app may
 * set the current face — so the select test asserts the applied-state
 * contract honestly: either the system picker surface appears for the
 * user to confirm, or the in-app "System watch face picker
 * unavailable" state is shown. It never asserts a face was applied
 * without that confirmation.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync
 * reflects on hidden InputManager APIs that no longer exist on current
 * releases. Text polling works for Wear Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class WatchWearFacesE2eTest {
    @Test
    fun launch_showsConduitStatusWithFacesEntry() {
        val device = launchWearMain(faces = false)
        assertTrue(
            "wear conduit status never showed a link state",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObjects(By.textStartsWith(LINK_PREFIX)).isNotEmpty()
            },
        )
        assertNotNull(
            "watch-faces entry missing from wear conduit status",
            scrollToObject(device, By.text(WATCH_FACES)),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun facesList_showsCatalogueFromInstalledFaceServices() {
        val device = launchWearMain(faces = true)
        assertNotNull(
            "wear faces screen never appeared",
            device.wait(Until.findObject(By.text(WATCH_FACES)), CONTENT_TIMEOUT_MS),
        )
        // The catalogue enumerates this app's own face services, so at
        // least one bundled face label (or, before loading settles, the
        // honest empty line) must be visible; scroll to prove list depth.
        assertTrue(
            "wear face catalogue showed neither a bundled face nor its honest empty state",
            pollUntil(CONTENT_TIMEOUT_MS) {
                KNOWN_FACES.any { device.findObject(By.text(it)) != null } ||
                    device.findObject(By.text(FACES_NONE)) != null
            },
        )
        val found = KNOWN_FACES.filter { scrollToObject(device, By.text(it)) != null }
        assertTrue(
            "no bundled watch face was listed (found=$found)",
            found.isNotEmpty(),
        )
        assertNotNull(
            "open-picker action missing from the wear face list",
            scrollToObject(device, By.text(OPEN_PICKER)),
        )
    }

    @Test
    fun selectFace_opensSystemPickerOrHonestUnavailable_appliedOnlyByConfirmation() {
        val device = launchWearMain(faces = true)
        assertNotNull(device.wait(Until.findObject(By.text(WATCH_FACES)), CONTENT_TIMEOUT_MS))
        val faceLabel = KNOWN_FACES.firstOrNull { scrollToObject(device, By.text(it)) != null }
        assertNotNull("no selectable face listed; catalogue is empty", faceLabel)
        device.findObject(By.text(faceLabel!!))!!.click()
        // Applied state contract: selection is confirmed in the system
        // picker, never set by this list. Accept exactly the two honest
        // outcomes — picker surface (foreign package) or the in-app
        // unavailable line — and fail on anything claiming success here.
        assertTrue(
            "tapping a face neither opened the system picker nor showed the unavailable state",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.currentPackageName != packageName() ||
                    device.findObject(By.text(PICKER_UNAVAILABLE)) != null
            },
        )
        if (device.currentPackageName != packageName()) {
            // Back out of the system picker: the face list returns, and
            // the face is only "Current" if the picker confirmed it —
            // which this test does not drive, so no such claim is made.
            device.pressBack()
            assertTrue(
                "face list did not return after leaving the system picker",
                pollUntil(CONTENT_TIMEOUT_MS) {
                    device.currentPackageName == packageName() &&
                        device.findObject(By.text(WATCH_FACES)) != null
                },
            )
        }
    }

    private fun packageName(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchWearMain(faces: Boolean): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        grantAllRequestedPermissions(
            instrumentation.uiAutomation,
            targetContext.packageManager,
            targetContext.packageName,
        )
        val intent =
            Intent(Intent.ACTION_MAIN).apply {
                component = ComponentName(targetContext.packageName, MAIN_ACTIVITY_CLASS)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
                if (faces) putExtra(EXTRA_SHOW_FACES, true)
            }
        targetContext.startActivity(intent)
        assertNotNull(
            "wear main screen never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(WATCH_FACES)), CONTENT_TIMEOUT_MS),
        )
        return device
    }

    private fun pollUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.nanoTime() + timeoutMs * NANOS_PER_MS
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }

    private fun scrollToObject(
        device: UiDevice,
        selector: androidx.test.uiautomator.BySelector,
    ): UiObject2? {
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
        val info =
            try {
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
        private const val MAX_SCROLLS = 10
        private const val SCROLL_STEPS = 12
        private const val SCROLL_SETTLE_MS = 400L

        private const val MAIN_ACTIVITY_CLASS = "com.vayunmathur.watch.wear.ui.WearMainActivity"
        private const val EXTRA_SHOW_FACES = "showFaces"

        private const val LINK_PREFIX = "Link:"
        private const val WATCH_FACES = "Watch faces"
        private const val FACES_NONE = "No watch faces"
        private const val OPEN_PICKER = "Open picker"
        private const val PICKER_UNAVAILABLE = "System watch face picker unavailable"

        /** A few of the 34 bundled faces (res/values/strings.xml face_* labels). */
        private val KNOWN_FACES =
            listOf(
                "Watch Analog",
                "Watch Pilot",
                "Watch Concentric",
                "Watch Digital Bold",
                "Watch Modular",
            )
    }
}
