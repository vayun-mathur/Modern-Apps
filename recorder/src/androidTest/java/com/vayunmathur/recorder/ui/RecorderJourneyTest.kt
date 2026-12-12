package com.vayunmathur.recorder.ui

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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Recorder journey (this module's first instrumented test): record, rename, delete — with effects.
 *
 * The microphone is granted before launch (RECORD_AUDIO is the app's only runtime permission).
 * An emulator microphone may capture silence; the assertions therefore never listen to the take —
 * they assert its saved effect: after ~2 s and Stop, a list row appears whose duration reads
 * non-zero ("0:01"/"0:02", never "0:00"), i.e. a real file + Room row were saved. Rename then
 * rewrites the row's title everywhere, and Delete removes the row again.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on hidden InputManager
 * APIs that no longer exist on current releases. Text polling works for Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class RecorderJourneyTest {

    @Test
    fun recordTwoSeconds_stop_rename_delete() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        // Grant the mic first, before the app can ask for it.
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        try {
            instrumentation.uiAutomation
                .executeShellCommand("pm grant $packageName android.permission.RECORD_AUDIO").close()
        } catch (ignored: Exception) {
            // Already granted above or not grantable; the list assertion below reports it.
        }

        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)

        assertNotNull(
            "recordings list never appeared; the app may have crashed on launch or the mic gate blocked it",
            device.wait(Until.findObject(By.desc(START_RECORDING)), CONTENT_TIMEOUT_MS),
        )
        val rowsBefore = device.findObjects(By.textContains(RECORDING_TITLE_PREFIX)).size

        // Record ~2 s, then stop. The FAB's description flips to Stop while recording.
        device.findObject(By.desc(START_RECORDING))!!.click()
        assertNotNull(
            "recording never started (stop control never appeared)",
            device.wait(Until.findObject(By.desc(STOP_RECORDING)), CONTENT_TIMEOUT_MS),
        )
        Thread.sleep(RECORD_MS)
        device.findObject(By.desc(STOP_RECORDING))!!.click()

        // Effect 1: a new recording row with a non-zero duration.
        assertTrue(
            "stopping saved no recording with a non-zero duration",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObjects(By.textContains(RECORDING_TITLE_PREFIX)).size > rowsBefore &&
                    hasNonZeroDurationRow(device)
            },
        )

        // Effect 2: rename rewrites the title in detail and back in the list.
        val row = device.findObjects(By.textContains(RECORDING_TITLE_PREFIX)).first()
        row.click()
        val rename = device.wait(Until.findObject(By.text(RENAME_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("rename action never appeared on the recording detail", rename)
        rename!!.click()
        assertNotNull("rename dialog never opened",
            device.wait(Until.findObject(By.text(RENAME_TITLE)), CONTENT_TIMEOUT_MS))
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("rename field never appeared", fields)
        fields!![0].click()
        fields[0].setText(RENAMED_TITLE)
        clickDialogButton(device, RENAME_TITLE, SAVE_BUTTON, CONTENT_TIMEOUT_MS)
        assertTrue(
            "renamed title never appeared",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(RENAMED_TITLE)) != null },
        )
        device.pressBack()
        assertTrue(
            "renamed recording was not listed under its new title",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(RENAMED_TITLE)) != null },
        )

        // Effect 3: delete removes the row.
        device.findObject(By.text(RENAMED_TITLE))!!.click()
        val delete = device.wait(Until.findObject(By.text(DELETE_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("delete action never appeared on the recording detail", delete)
        delete!!.click()
        clickDialogButton(device, DELETE_TITLE, DELETE_BUTTON, CONTENT_TIMEOUT_MS)
        assertTrue(
            "deleted recording is still listed",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.text(RENAMED_TITLE)) == null },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    /** True when some recording row's supporting line carries a 0:01..0:09-style non-zero duration. */
    private fun hasNonZeroDurationRow(device: UiDevice): Boolean =
        device.findObjects(By.textContains(DURATION_SEPARATOR)).any { obj ->
            NON_ZERO_DURATION.containsMatchIn(obj.text ?: "")
        }

    private fun pollUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }


    private fun clickDialogButton(device: UiDevice, dialogTitle: String, buttonText: String, timeoutMs: Long) {
        val title = device.wait(Until.findObject(By.text(dialogTitle)), timeoutMs)
        assertNotNull("dialog $dialogTitle never appeared", title)
        var node = title!!.parent
        repeat(DIALOG_PARENT_DEPTH) {
            val current = node ?: throw AssertionError("button $buttonText not inside $dialogTitle dialog")
            val match = findTextInTree(current, buttonText)
            if (match != null) { match.click(); return }
            node = current.parent
        }
        throw AssertionError("button $buttonText not inside $dialogTitle dialog")
    }

    private fun findTextInTree(root: UiObject2, text: String): UiObject2? {
        val queue = ArrayDeque<UiObject2>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.text == text) return node
            queue.addAll(node.children)
        }
        return null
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
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 250L
        private const val RECORD_MS = 2_000L
        private const val DIALOG_PARENT_DEPTH = 8
        private const val START_RECORDING = "Start recording"
        private const val STOP_RECORDING = "Stop recording"
        private const val RECORDING_TITLE_PREFIX = "Recording "
        private const val DURATION_SEPARATOR = "·"
        private const val RENAME_BUTTON = "Rename"
        private const val DELETE_BUTTON = "Delete"
        private const val RENAME_TITLE = "Rename recording"
        private const val DELETE_TITLE = "Delete recording"
        private const val SAVE_BUTTON = "Save"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private const val RENAMED_TITLE = "Journey Recording Renamed"
        private val NON_ZERO_DURATION = Regex("0:0[1-9]")

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )

    }
}
