package com.vayunmathur.euicc.ui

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
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for the eUICC LPA: ProfileDetail, DeviceInfo,
 * ScanQr's honest camera state, and the Rename/Enable dialogs.
 *
 * Seeded profiles are IMPOSSIBLE at device level from androidTest:
 * the only fake eUICC (`FakeEuiccTelephonyShadow` / `FakeEuicc` in
 * `src/test`) is a Robolectric shadow that runs in host unit tests,
 * and the real profile list comes from privileged telephony
 * (`WRITE_EMBEDDED_SUBSCRIPTIONS` and friends, inert when sideloaded;
 * `LuiActivity` itself is guarded by `BIND_EUICC_SERVICE` and cannot
 * be started by a test). Rename/Enable are dialog routes keyed by a
 * profile ICCID, so with no constructible profile they cannot be
 * opened — the tests below assert exactly that privileged/empty gate
 * instead of faking a profile, and exercise ProfileDetail only when
 * the device genuinely reports a profile row.
 *
 * Entry is the permission-free exported AddEsimActivity with no code,
 * which the app routes to Route.AddSim (see FullE2eTest). Back from
 * there lands on the profile-list root.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun profileDetail_deviceProfileIfPresent_elseExplicitEmptyGate() {
        val device = launchAddSim()
        device.pressBack()
        if (device.wait(Until.findObject(By.text(SET_UP_TITLE)), SHORT_MS) != null) {
            // Explicit gate: an empty eUICC shows the setup state, there
            // is no profile row to open, and no detail field renders.
            waitText(device, SET_UP_TITLE)
            waitText(device, SET_UP_BODY)
            assertNull(
                "profile detail must not render without a profile",
                device.findObject(By.text(PROFILE_STATUS_LABEL)),
            )
            assertNull(
                "profile detail must not render without a profile",
                device.findObject(By.text(PROFILE_ICCID_LABEL)),
            )
            assertEquals(packageName(), device.currentPackageName)
            return
        }
        // A real profile is reported: open its row and assert the
        // detail screen's status/ICCID fields.
        openFirstProfileRow(device)
        waitText(device, PROFILE_STATUS_LABEL)
        waitText(device, PROFILE_ICCID_LABEL)
        waitAny(device, PROFILE_ENABLED, PROFILE_DISABLED)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun deviceInfo_showsEuiccInfoAndNotificationsState() {
        val device = launchAddSim()
        device.pressBack()
        clickText(device, DEVICE_INFO_TITLE)
        waitText(device, EUICC_INFO_TITLE)
        waitText(device, EID_LABEL)
        // No readable eUICC (the emulator case) reports EID not found;
        // a real one shows its SGP.22 version row either way.
        waitText(device, SGP22_LABEL)
        waitText(device, NOTIFICATIONS_TITLE)
        assertNotNull(
            "device info never settled on an EID or notifications state",
            device.findObject(By.text(EID_NOT_FOUND))
                ?: device.findObject(By.text(NO_NOTIFICATIONS)),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun scanQr_honestCameraState() {
        val device = launchAddSim()
        clickText(device, SCAN_QR_BUTTON)
        // The grant pass grants CAMERA where the shell can, so the
        // honest states are: the live viewfinder, the camera-error
        // fallback (no usable camera on an emulator), or the permission
        // wall if the grant did not take. Any of them is the real
        // ScanQr screen; a QR result/download can never appear here.
        waitAny(
            device,
            SCAN_QR_TITLE,
            CAMERA_ERROR,
            CAMERA_PERMISSION_TITLE,
        )
        assertNotNull(
            "scan screen never showed a viewfinder, camera error, or permission wall",
            device.findObject(By.desc(VIEWFINDER_DESC))
                ?: device.findObject(By.text(CAMERA_ERROR))
                ?: device.findObject(By.text(CAMERA_PERMISSION_TITLE)),
        )
        assertNull(
            "no download may start from an unscanned QR screen",
            device.findObject(By.text(DOWNLOAD_TITLE)),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun renameEnableDialogs_privilegedGate_notReachableWithoutProfile() {
        val device = launchAddSim()
        device.pressBack()
        // The dialogs are Route destinations keyed by ICCID; with no
        // device-level profile constructible from androidTest (see the
        // class doc) there is no row whose Rename/Enable actions could
        // push them. Assert the gate honestly: the empty/unavailable
        // home state is showing and neither dialog is present.
        waitAny(device, SET_UP_TITLE, EUICC_UNAVAILABLE, AVAILABLE_CARRIERS)
        assertNull(
            "rename dialog must not be reachable without a profile",
            device.findObject(By.text(RENAME_TITLE)),
        )
        assertNull(
            "enable dialog must not be reachable without a profile",
            device.findObject(By.text(ENABLE_DIALOG_TITLE)),
        )
        assertNull(
            "disable dialog must not be reachable without a profile",
            device.findObject(By.text(DISABLE_DIALOG_TITLE)),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    /** Taps the first profile row on the home list. */
    private fun openFirstProfileRow(device: UiDevice) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val candidate = device.findObjects(By.clickable(true)).firstOrNull { obj ->
                !obj.text.isNullOrBlank() &&
                    obj.text != ADD_SIM_TITLE &&
                    obj.text != DEVICE_INFO_TITLE
            }
            if (candidate != null) {
                val bounds = candidate.visibleBounds
                device.click(bounds.centerX(), bounds.centerY())
                Thread.sleep(600)
                return
            }
            Thread.sleep(250)
        }
        throw AssertionError("no profile row appeared on the home list")
    }

    // -- Launch / helpers (UiAutomator pattern copied from FullE2eTest) --

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchAddSim(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val pkg = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, pkg)
        val intent = Intent()
            .setComponent(ComponentName(pkg, ADD_ESIM_ACTIVITY))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
        waitText(device, SCAN_QR_BUTTON)
        return device
    }

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        return checkNotNull(obj) { "never appeared: $text" }
    }

    private fun waitAny(device: UiDevice, vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                device.findObject(By.text(t))?.let { return t }
            }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    private fun clickText(device: UiDevice, text: String) {
        val obj = waitText(device, text)
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
    }

    private fun grantAll(ua: UiAutomation, pm: PackageManager, pkg: String) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: SecurityException) {
                // Privileged/signature permissions are not shell-grantable.
            } catch (_: IOException) {
                // Shell pipe failed; content assertions report any gate.
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (_: SecurityException) {
                // Appop unavailable on this release.
            } catch (_: IOException) {
                // Shell pipe failed; content assertions report any gate.
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 3_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val ADD_ESIM_ACTIVITY = "com.vayunmathur.euicc.platform.AddEsimActivity"
        const val SCAN_QR_BUTTON = "Scan QR code"
        const val ADD_SIM_TITLE = "Add SIM"
        const val SET_UP_TITLE = "Set up an eSIM"
        const val SET_UP_BODY = "Add an eSIM using a QR or activation code."
        const val PROFILE_STATUS_LABEL = "Status"
        const val PROFILE_ICCID_LABEL = "ICCID"
        const val PROFILE_ENABLED = "Enabled"
        const val PROFILE_DISABLED = "Disabled"
        const val DEVICE_INFO_TITLE = "Device info"
        const val EUICC_INFO_TITLE = "eUICC info"
        const val EID_LABEL = "EID number"
        const val EID_NOT_FOUND = "EID not found"
        const val SGP22_LABEL = "SGP.22 version"
        const val NOTIFICATIONS_TITLE = "Pending notifications"
        const val NO_NOTIFICATIONS = "No pending notifications"
        const val SCAN_QR_TITLE = "Scan QR code"
        const val VIEWFINDER_DESC = "QR code camera viewfinder"
        const val CAMERA_ERROR = "Camera unavailable. Enter the activation code manually instead."
        const val CAMERA_PERMISSION_TITLE = "Camera permission required"
        const val DOWNLOAD_TITLE = "Confirm your network"
        const val EUICC_UNAVAILABLE = "eUICC unavailable"
        const val AVAILABLE_CARRIERS = "Available carriers"
        const val RENAME_TITLE = "Rename profile"
        const val ENABLE_DIALOG_TITLE = "Switch carrier?"
        const val DISABLE_DIALOG_TITLE = "Disable carrier?"
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
