package com.vayunmathur.notes.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/** Shared Android 16-safe UiAutomator helpers for `:notes` instrumented E2E tests. */
internal object NotesE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val GATE_TIMEOUT_MS = 5_000L
    const val POLL_MS = 150L
    const val SAVE_SETTLE_MS = 800L
    const val SEARCH_PLACEHOLDER = "Search"
    const val EDITOR_TITLE_HINT = "Title"
    const val ADD_DESCRIPTION = "Add"
    const val ADD_TAG_HINT = "Add tag"
    const val EDIT_TEXT_CLASS = "android.widget.EditText"
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun clearA11yCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
        }
    }

    fun pollObject(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            clearA11yCache()
            device.findObject(selector)?.let { return it }
            if (SystemClock.uptimeMillis() >= deadline) return null
            SystemClock.sleep(POLL_MS)
        }
    }

    fun waitObject(
        device: UiDevice,
        selector: BySelector,
        message: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val found = pollObject(device, selector, timeoutMs)
        assertNotNull(message, found)
        return found!!
    }

    fun waitText(
        device: UiDevice,
        text: String,
        message: String = "expected text never appeared: '$text'",
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 = waitObject(device, By.text(text), message, timeoutMs)

    fun waitDesc(
        device: UiDevice,
        desc: String,
        message: String = "expected description never appeared: '$desc'",
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 = waitObject(device, By.desc(desc), message, timeoutMs)

    fun waitEditTexts(
        device: UiDevice,
        minCount: Int,
        message: String = "expected at least $minCount EditTexts",
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): List<UiObject2> {
        var found: List<UiObject2> = emptyList()
        val ok =
            pollUntil(timeoutMs) {
                found = device.findObjects(By.clazz(EDIT_TEXT_CLASS))
                found.size >= minCount
            }
        assertTrue("$message (found ${found.size})", ok)
        return found
    }

    fun pollUntil(
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            val matched =
                try {
                    condition()
                } catch (_: StaleObjectException) {
                    false
                }
            if (matched) return true
            SystemClock.sleep(POLL_MS)
        }
        clearA11yCache()
        return try {
            condition()
        } catch (_: StaleObjectException) {
            false
        }
    }

    fun clickSafe(
        device: UiDevice,
        selector: BySelector,
        message: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            val target = pollObject(device, selector, (deadline - SystemClock.uptimeMillis()).coerceAtLeast(POLL_MS))
            assertNotNull(message, target)
            try {
                target!!.click()
                return
            } catch (_: StaleObjectException) {
                if (SystemClock.uptimeMillis() >= deadline) {
                    throw AssertionError("$message (node stayed stale)")
                }
                SystemClock.sleep(POLL_MS)
            }
        }
    }

    fun launchList(instrumentation: Instrumentation): UiDevice {
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            pollObject(device, By.text(PERMISSION_GATE_TITLE), GATE_TIMEOUT_MS),
        )
        waitText(
            device,
            SEARCH_PLACEHOLDER,
            "notes list never appeared; the app may have crashed on launch",
            CONTENT_TIMEOUT_MS,
        )
        assertEquals(packageName, device.currentPackageName)
        return device
    }

    /**
     * Leaves the note editor via its in-app top-bar Back button (scoped to [packageName] so
     * SystemUI's IME-collapse chevron is never tapped) and waits for the notes list chrome.
     */
    fun navigateBackToList(
        device: UiDevice,
        packageName: String,
    ) {
        val backSelector = By.pkg(packageName).clickable(true).hasDescendant(By.desc("Back"))
        val appBack =
            pollObject(device, backSelector, SHORT_TIMEOUT_MS)
                ?: pollObject(device, By.pkg(packageName).desc("Back"), SHORT_TIMEOUT_MS)
        if (appBack != null) {
            appBack.click()
        } else {
            device.pressBack()
            if (pollObject(device, By.text(SEARCH_PLACEHOLDER), SHORT_TIMEOUT_MS) == null) {
                device.pressBack()
            }
        }
        waitText(device, SEARCH_PLACEHOLDER, "did not return to notes list", CONTENT_TIMEOUT_MS)
    }

    /**
     * Types [tag] into the editor's `TagInputField` (`EditText` index 1, between Title and Body)
     * and commits it so the tag chip appears in the editor.
     */
    fun addTagInEditor(
        device: UiDevice,
        tag: String,
    ) {
        waitText(device, ADD_TAG_HINT, "add-tag field never appeared in the note editor", CONTENT_TIMEOUT_MS)
        val fields = waitEditTexts(device, minCount = 3, message = "editor fields missing for tag entry")
        fields[1].click()
        fields[1].setText(tag)
        device.pressEnter()
        if (!pollUntil(SHORT_TIMEOUT_MS) { device.findObject(By.desc("Remove tag $tag")) != null }) {
            val retryFields = waitEditTexts(device, minCount = 3, message = "editor fields missing on tag retry")
            retryFields[1].click()
            retryFields[1].setText("$tag,")
        }
        assertTrue(
            "tag $tag was not added to the note",
            pollUntil(CONTENT_TIMEOUT_MS) { device.findObject(By.desc("Remove tag $tag")) != null },
        )
    }

    /**
     * Creates a note from the notes list by opening the Add FAB, filling Title (`fields[0]`),
     * Body (`fields[2]` — the `OdfMarkdownEditorField`, after `fields[1]` which is the Add-tag
     * field), optional tag, returning to the list, and confirming the note is listed.
     */
    fun createNote(
        device: UiDevice,
        packageName: String,
        title: String,
        body: String,
        tag: String? = null,
    ) {
        clickSafe(
            device,
            By.clickable(true).hasDescendant(By.desc(ADD_DESCRIPTION)),
            "add button never appeared",
            CONTENT_TIMEOUT_MS,
        )
        waitText(device, EDITOR_TITLE_HINT, "note editor never opened", CONTENT_TIMEOUT_MS)
        val titleFields = waitEditTexts(device, minCount = 3, message = "editor fields never appeared")
        titleFields[0].click()
        titleFields[0].setText(title)

        val bodyFields = waitEditTexts(device, minCount = 3, message = "editor body field never appeared")
        bodyFields[2].click()
        bodyFields[2].setText(body)

        if (tag != null) addTagInEditor(device, tag)
        SystemClock.sleep(SAVE_SETTLE_MS)
        navigateBackToList(device, packageName)
        waitText(device, title, "created note '$title' is not listed", CONTENT_TIMEOUT_MS)
    }

    fun grantAllRequestedPermissions(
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
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }
}
