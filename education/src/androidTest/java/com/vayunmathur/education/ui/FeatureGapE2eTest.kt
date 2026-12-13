package com.vayunmathur.education.ui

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
 * Feature-gap e2e for education: VideoPlayer, a K-2 lesson, Badges, the
 * parent-area PIN gate, and the deadline picker.
 *
 * Honest-only notes:
 * - VideoPlayer streams an MP4 over the network (the app's only network
 *   use). This test asserts the player destination opened — its scaffold
 *   title plus its "Video progress" seek bar, or the honest
 *   "Couldn't load video" / Retry error chrome when the network fails. It
 *   never asserts decoded frames or playback position.
 * - Route.K2Lesson's big Watch/Play tiles have no live entry point today:
 *   K2HomePage is not wired into HomePage (which always shows the unified
 *   Scholar catalog) and UnitPage pushes Route.LessonScreen. So the K-2
 *   test opens the bundled K-2 lesson through the catalog and asserts the
 *   lesson chrome that actually opens (Watch section, its video row, and
 *   the exercise button), not the unreachable tile page.
 * - The deadline test opens the real date-picker dialog and cancels. It
 *   does not set a date: a Material date cell is identified only by its
 *   runtime month/day label, so no deterministic constant names a cell
 *   that exists in every run month.
 *
 * Deterministic constants below are the bundled content-pack titles in
 * `src/main/assets/content/math_k2.json` and fixed test inputs (PIN, seed
 * names). UiDevice polling mirrors FullE2eTest in this module.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun videoPlayer_fromK2Lesson_showsPlayerChrome() {
        val device = launch()
        openK2Lesson(device)

        clickText(device, VIDEO_TITLE)
        // Player destination: the video title becomes the scaffold title.
        waitText(device, VIDEO_TITLE)
        val seekBar = device.wait(Until.findObject(By.desc(VIDEO_SEEK_DESC)), CONTENT_TIMEOUT_MS)
        val retry = device.findObject(By.text(RETRY_LABEL))
        assertNotNull(
            "video player showed neither its seek bar nor its load-error chrome",
            seekBar ?: retry,
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun k2Lesson_fromCatalog_showsWatchAndExercise() {
        val device = launch()
        openK2Lesson(device)

        waitText(device, WATCH_LABEL)
        waitText(device, VIDEO_TITLE)
        waitText(device, EXERCISE_TITLE)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun badges_fromHome_showsBadgeGallery() {
        val device = launch()
        clickBadges(device)

        // Title is band-dependent: "My Stickers" for K-2, "Badges" otherwise.
        val stickers = device.wait(Until.findObject(By.text(STICKERS_TITLE)), CONTENT_TIMEOUT_MS)
        val badges = device.findObject(By.text(BADGES_TITLE))
        assertNotNull("badge gallery showed neither its K-2 nor its standard title", stickers ?: badges)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun parentPin_setThenGate_rejectsWrongAndAcceptsCorrect() {
        val device = launch()
        openParentSettings(device)

        // Create (or reset) the fixed PIN in Parent settings, then re-enter
        // so the PIN gate (Route.ParentGate) is what opens.
        scrollUntilVisible(device, NEW_PIN_LABEL)
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("parent settings fields never appeared", fields)
        assertTrue("parent settings has no text fields", fields!!.isNotEmpty())
        val pinField = fields.lastOrNull { it.text.isNullOrEmpty() } ?: fields.last()
        pinField.click()
        pinField.setText(CORRECT_PIN)
        clickText(device, SAVE_LABEL)
        device.pressBack()
        waitText(device, LEARN_TITLE)

        openParentArea(device)
        waitText(device, GATE_TITLE)
        enterPin(device, WRONG_PIN)
        clickText(device, ENTER_LABEL)
        waitText(device, INCORRECT_PIN_LABEL)
        assertNotNull("gate dismissed after a wrong PIN", device.findObject(By.text(GATE_TITLE)))
        assertNull(
            "parent settings opened after a wrong PIN",
            device.findObject(By.text(PARENT_TITLE)),
        )

        enterPin(device, CORRECT_PIN)
        clickText(device, ENTER_LABEL)
        waitText(device, PARENT_TITLE)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun deadline_fromParent_opensDatePicker() {
        val device = launch()
        openParentSettings(device)

        scrollUntilVisible(device, DEADLINES_LABEL)
        waitText(device, DEADLINES_LABEL)
        scrollUntilVisible(device, SET_DATE_LABEL)
        clickText(device, SET_DATE_LABEL)

        // Route.DeadlineDatePickerDialog: a Material DatePickerDialog whose
        // deterministic chrome is its OK / Cancel actions (see class doc
        // for why no date is confirmed).
        waitText(device, OK_LABEL)
        waitText(device, CANCEL_LABEL)
        clickText(device, CANCEL_LABEL)
        waitText(device, PARENT_TITLE)
        assertEquals(packageName(), device.currentPackageName)
    }

    // -- Journey helpers (UiAutomator pattern copied from FullE2eTest) --

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launch(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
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
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "learn catalog never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(LEARN_TITLE)), CONTENT_TIMEOUT_MS),
        )
        return device
    }

    /** Catalog -> K-2 course -> unit -> lesson (bundled math_k2.json titles). */
    private fun openK2Lesson(device: UiDevice) {
        clickText(device, COURSE_TITLE)
        clickText(device, UNIT_TITLE)
        clickText(device, LESSON_TITLE)
        waitText(device, LESSON_TITLE)
    }

    private fun openParentArea(device: UiDevice) {
        val settings = device.wait(Until.findObject(By.desc(SETTINGS_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("Settings action never appeared on the catalog", settings)
        settings!!.click()
        device.waitForIdle()
    }

    /**
     * Opens Parent settings, passing the PIN gate with this test's fixed PIN
     * when a previous run already set one. With no PIN set, Settings opens
     * Parent settings directly (openParentArea in HomePage).
     */
    private fun openParentSettings(device: UiDevice) {
        openParentArea(device)
        val gate = device.wait(Until.findObject(By.text(GATE_TITLE)), SHORT_TIMEOUT_MS)
        if (gate != null) {
            enterPin(device, CORRECT_PIN)
            clickText(device, ENTER_LABEL)
        }
        waitText(device, PARENT_TITLE)
    }

    private fun enterPin(device: UiDevice, pin: String) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("PIN field never appeared", fields)
        assertTrue("PIN field missing", fields!!.isNotEmpty())
        fields[0].click()
        fields[0].setText(pin)
    }

    /**
     * The Scholar home's badges action is an icon with no content
     * description, so it is reached as the top-bar clickable immediately
     * left of the described Settings action. Fails honestly if that
     * neighbouring clickable is not present.
     */
    private fun clickBadges(device: UiDevice) {
        val settings = device.wait(Until.findObject(By.desc(SETTINGS_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("Settings action never appeared on the catalog", settings)
        val settingsBounds = settings!!.visibleBounds
        val centerY = settingsBounds.centerY()
        val topBarRange = (centerY - TOP_BAR_TOLERANCE_PX)..(centerY + TOP_BAR_TOLERANCE_PX)
        val neighbour = device.findObjects(By.clickable(true))
            .filter { it.visibleBounds.centerY() in topBarRange }
            .filter { it.visibleBounds.height() <= TOP_BAR_BUTTON_MAX_PX }
            .filter { it.visibleBounds.centerX() < settingsBounds.centerX() }
            .maxByOrNull { it.visibleBounds.centerX() }
        assertNotNull("no top-bar clickable left of Settings; badges action not found", neighbour)
        neighbour!!.click()
        device.waitForIdle()
    }

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), CONTENT_TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun clickText(device: UiDevice, text: String) {
        scrollUntilVisible(device, text)
        val obj = waitText(device, text)
        val clickable = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.text(text))),
            SHORT_TIMEOUT_MS,
        )
        if (clickable != null) {
            clickable.click()
        } else {
            val bounds = obj.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
        device.waitForIdle()
    }

    private fun scrollUntilVisible(device: UiDevice, text: String) {
        repeat(MAX_SCROLLS) {
            if (device.findObject(By.text(text)) != null) return
            device.swipe(500, 1200, 500, 400, SCROLL_STEPS)
            device.waitForIdle()
        }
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
                // Not a headlessly grantable permission: nothing to do.
            } catch (ignored: IOException) {
                // Shell pipe failed: the permission stays ungranted and the
                // content assertions below report it.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release: the gate assertion reports it.
            } catch (ignored: IOException) {
                // Shell pipe failed: the gate assertion below reports it.
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val SHORT_TIMEOUT_MS = 3_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val MAX_SCROLLS = 8
        private const val SCROLL_STEPS = 20
        private const val TOP_BAR_TOLERANCE_PX = 80
        private const val TOP_BAR_BUTTON_MAX_PX = 200
        private const val LEARN_TITLE = "Learn"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val SETTINGS_DESC = "Settings"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        // Bundled math_k2.json titles (fixed content pack).
        private const val COURSE_TITLE = "Counting and shapes"
        private const val UNIT_TITLE = "Counting"
        private const val LESSON_TITLE = "Count to 5"
        private const val VIDEO_TITLE = "Counting with small numbers"
        private const val EXERCISE_TITLE = "Count with me"
        private const val WATCH_LABEL = "Watch"
        private const val VIDEO_SEEK_DESC = "Video progress"
        private const val RETRY_LABEL = "Retry"
        private const val STICKERS_TITLE = "My Stickers"
        private const val BADGES_TITLE = "Badges"
        private const val GATE_TITLE = "Grown-ups only"
        private const val PARENT_TITLE = "Parent settings"
        private const val NEW_PIN_LABEL = "New PIN"
        private const val SAVE_LABEL = "Save"
        private const val ENTER_LABEL = "Enter"
        private const val INCORRECT_PIN_LABEL = "Incorrect PIN"
        private const val DEADLINES_LABEL = "Module deadlines"
        private const val SET_DATE_LABEL = "Set date"
        private const val OK_LABEL = "OK"
        private const val CANCEL_LABEL = "Cancel"
        private const val CORRECT_PIN = "2468"
        private const val WRONG_PIN = "0000"

        /**
         * Special access behind some apps' gates: exact alarms + full-screen intent
         * have no pm-grantable permission, but the shell can flip their appops.
         * Ignored where the appop does not exist; the gate assertion reports it.
         */
        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
