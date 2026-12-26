package com.vayunmathur.share.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.library.ui.DynamicTheme
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared deterministic harness for `:share` on-device E2E tests.
 *
 * Uses [UiDevice] polling with monotonic [SystemClock.uptimeMillis] deadlines
 * rather than Compose's Espresso rule (whose idle-sync reflects on removed
 * hidden InputManager APIs on current Android releases).
 */
internal object ShareE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val POLL_INTERVAL_MS = 100L

    const val APP_TITLE = "Share"
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val PERMISSION_GRANT_LABEL = "Grant"
    const val NEARBY_DEVICES_TITLE = "Nearby devices"
    const val NO_FILES_SELECTED = "No files selected"
    const val PICK_FILES_LABEL = "Pick files"
    const val ADD_FILES_LABEL = "Add files"
    const val CLEAR_LABEL = "Clear"
    const val NO_DEVICES_FOUND = "No devices found"
    const val SCANNING_LABEL = "Scanning…"
    const val SCAN_LABEL = "Scan"
    const val STOP_LABEL = "Stop"
    const val NO_FILE_PICKER = "No file picker available"
    const val PICK_FILES_FIRST = "Pick files first"
    const val WAITING_FOR_NETWORK = "Waiting for network…"
    const val SOURCE_WIFI = "Wi-Fi"
    const val SOURCE_BLUETOOTH = "Bluetooth"
    const val SOURCE_BOTH = "Wi-Fi • Bluetooth"
    const val SOURCE_AIRDROP = "AirDrop"
    const val CONNECTING_LABEL = "Connecting…"
    const val WAITING_FOR_ACCEPT = "Waiting for recipient to accept…"
    const val SENT_LABEL = "Sent"
    const val SEND_FAILED_LABEL = "Send failed"
    const val UNKNOWN_STATE_LABEL = "Unknown state"
    const val TRANSFER_PROGRESS_DESC = "Transfer progress"
    const val CANCEL_LABEL = "Cancel"
    const val DONE_LABEL = "Done"
    const val DISMISS_LABEL = "Dismiss"
    const val POPUP_TITLE = "Send to a nearby device"
    const val POPUP_PERMISSION_NEEDED = "Bluetooth and Wi-Fi permissions required"
    const val TILE_LABEL = "Nearby Share"
    const val TILE_SUBTITLE_OFF = "Off"
    const val TILE_SUBTITLE_NEEDS_PERMISSION = "Needs notification permission"

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun instrumentation(): Instrumentation = InstrumentationRegistry.getInstrumentation()

    fun device(): UiDevice = UiDevice.getInstance(instrumentation())

    fun targetPackage(): String = instrumentation().targetContext.packageName

    fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation = instrumentation().uiAutomation,
        packageManager: PackageManager = instrumentation().targetContext.packageManager,
        packageName: String = targetPackage(),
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
            } catch (_: SecurityException) {
                // Not headlessly grantable; downstream assertions report missing grants.
            } catch (_: IOException) {
                // Shell pipe failed; downstream assertions report missing grants.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
                // Appop absent on this API level.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    /**
     * Grants all requested permissions, launches `MainActivity` fresh, waits for
     * `Route.Loading` to resolve onto `Route.Share`, and confirms the permission
     * gate did not block entry.
     */
    fun launchMainActivity(): UiDevice {
        val inst = instrumentation()
        val device = UiDevice.getInstance(inst)
        val context = inst.targetContext
        val packageName = context.packageName
        grantAllRequestedPermissions(inst.uiAutomation, context.packageManager, packageName)

        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)

        assertNotNull(
            "send screen never appeared; the app may have crashed or the permission gate blocked it",
            device.wait(Until.findObject(By.text(NEARBY_DEVICES_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.findObject(By.text(PERMISSION_GATE_TITLE)),
        )
        return device
    }

    /**
     * Launches a bare [ComponentActivity] in the target app and composes [content]
     * inside [DynamicTheme], ready for real [UiDevice] inspection and touch input.
     */
    fun launchCompose(content: @Composable () -> Unit): ActivityScenario<ComponentActivity> {
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        scenario.onActivity { activity ->
            activity.setContent {
                DynamicTheme {
                    content()
                }
            }
        }
        return scenario
    }

    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { instrumentation().uiAutomation.clearCache() }
        }
    }

    /** Monotonic deadline polling using [SystemClock.uptimeMillis]. */
    fun pollUntil(
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        pollMs: Long = POLL_INTERVAL_MS,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (condition()) return true
            SystemClock.sleep(pollMs)
        }
        clearAccessibilityCache()
        return condition()
    }

    fun waitForText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        var found: UiObject2? = null
        pollUntil(timeoutMs) {
            found = device.findObject(By.text(text))
            found != null
        }
        assertNotNull("expected text never appeared: \"$text\"", found)
        return found!!
    }

    fun waitForTextContains(
        device: UiDevice,
        substring: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val found = device.wait(Until.findObject(By.textContains(substring)), timeoutMs)
        assertNotNull("expected text substring never appeared: \"$substring\"", found)
        return found!!
    }

    fun waitForDesc(
        device: UiDevice,
        description: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val found = device.wait(Until.findObject(By.desc(description)), timeoutMs)
        assertNotNull("expected contentDescription never appeared: \"$description\"", found)
        return found!!
    }

    fun waitForTextGone(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        assertTrue(
            "text remained visible past ${timeoutMs}ms: \"$text\"",
            pollUntil(timeoutMs) { device.findObject(By.text(text)) == null },
        )
    }

    fun clickText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val node = waitForText(device, text, timeoutMs)
        val clickable = device.findObject(By.clickable(true).hasDescendant(By.text(text)))
        if (clickable != null) {
            clickable.click()
        } else {
            val bounds = node.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
    }
}
