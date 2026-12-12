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
 * Comprehensive effect e2e for education: real UI journeys asserting
 * effects in the accessibility tree, not just that a screen survives.
 *
 * Journeys (bundled offline content, fixed titles/questions from
 * `math_elementary.json`):
 * 1. Course -> unit -> lesson, asserting the lesson's own content.
 * 2. Lesson exercise quiz answered end to end, asserting the score on
 *    the results screen.
 * 3. Parent gate: a wrong PIN is rejected with the gate's error text
 *    and the gate stays up (parent settings never open).
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync
 * reflects on hidden InputManager APIs that no longer exist on current
 * releases (see FullE2eTest). All strings below are read from
 * `src/main` (strings.xml, bundled content packs, ParentGatePage).
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {

    @Test
    fun courseToLesson_showsLessonContent() {
        val device = launch()
        // Catalog (ScholarHomeScreen) -> course -> unit -> lesson.
        clickText(device, COURSE_TITLE)
        clickText(device, UNIT_MULTIPLICATION)
        clickText(device, LESSON_MULTIPLICATION)
        // LessonPage effect: the lesson's video row and exercise button.
        waitText(device, VIDEO_INTRO)
        waitText(device, EXERCISE_GROUPS)
        assertEquals(device.currentPackageName, packageOf(device))
    }

    @Test
    fun quiz_answerAllQuestions_showsScoreOnResults() {
        val device = launch()
        clickText(device, COURSE_TITLE)
        clickText(device, UNIT_FRACTIONS)
        clickText(device, LESSON_FRACTION)
        clickText(device, EXERCISE_FRACTIONS)
        // Q1 (multiple choice): "Which fraction means one out of two
        // equal parts?" — the correct choice is 1/2.
        waitText(device, QUESTION_FRACTION_HALF)
        clickText(device, ANSWER_HALF)
        clickText(device, CHECK_BUTTON)
        waitText(device, CORRECT_FEEDBACK)
        clickText(device, NEXT_BUTTON)
        // Q2 (short text): pizza fraction — type the fixed answer 1/4.
        waitTextContains(device, QUESTION_PIZZA_SNIPPET)
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
        assertNotNull("quiz answer field never appeared", fields)
        assertTrue("quiz answer field missing", fields!!.isNotEmpty())
        fields[0].click()
        fields[0].setText(ANSWER_QUARTER)
        clickText(device, CHECK_BUTTON)
        waitText(device, CORRECT_FEEDBACK)
        clickText(device, FINISH_BUTTON)
        // ResultsPage effect: the score line and the Results title.
        waitText(device, RESULTS_TITLE)
        waitTextContains(device, SCORE_TWO_OF_TWO)
        assertEquals(device.currentPackageName, packageOf(device))
    }

    @Test
    fun parentGate_wrongPin_rejectedAndGateStays() {
        val device = launch()
        openParentArea(device)
        if (device.findObject(By.text(GATE_TITLE)) == null) {
            // No PIN yet: parent settings opened directly. Create the
            // fixed PIN so the gate exists, then leave and re-enter.
            waitText(device, PARENT_TITLE)
            scrollUntilVisible(device, NEW_PIN_LABEL)
            val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
            assertNotNull("parent settings fields never appeared", fields)
            val pinField = fields!!.lastOrNull { it.text.isNullOrEmpty() } ?: fields.last()
            pinField.click()
            pinField.setText(CORRECT_PIN)
            clickText(device, SAVE_BUTTON)
            device.pressBack()
            waitText(device, LEARN_TITLE)
            openParentArea(device)
        }
        // Gate is up: enter the fixed wrong PIN and submit.
        waitText(device, GATE_TITLE)
        val pinFields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
        assertNotNull("PIN field never appeared", pinFields)
        assertTrue("PIN field missing", pinFields!!.isNotEmpty())
        pinFields[0].click()
        pinFields[0].setText(WRONG_PIN)
        clickText(device, ENTER_BUTTON)
        // Effect: rejection text appears and the gate stays; the
        // parent settings surface does not open.
        waitText(device, INCORRECT_PIN)
        assertNotNull(
            "gate dismissed after a wrong PIN",
            device.findObject(By.text(GATE_TITLE)),
        )
        assertNull(
            "parent settings opened after a wrong PIN",
            device.findObject(By.text(PARENT_TITLE)),
        )
        assertEquals(device.currentPackageName, packageOf(device))
    }

    // -- Journey helpers (copied UiAutomator pattern from FullE2eTest) --

    private fun packageOf(device: UiDevice): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launch(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
        waitText(device, LEARN_TITLE)
        return device
    }

    private fun openParentArea(device: UiDevice) {
        val settings = device.wait(Until.findObject(By.desc(SETTINGS_DESC)), TIMEOUT_MS)
        assertNotNull("Settings action never appeared", settings)
        settings!!.click()
    }

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun waitTextContains(device: UiDevice, snippet: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.textContains(snippet)), TIMEOUT_MS)
        assertNotNull("never appeared (contains): $snippet", obj)
        return obj!!
    }

    private fun scrollUntilVisible(device: UiDevice, text: String) {
        repeat(8) {
            if (device.findObject(By.text(text)) != null) return
            device.swipe(500, 1200, 500, 400, 20)
            Thread.sleep(300)
        }
    }

    private fun clickText(device: UiDevice, text: String) {
        scrollUntilVisible(device, text)
        val obj = waitText(device, text)
        val clickable = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.text(text))),
            SHORT_MS,
        )
        if (clickable != null) {
            clickable.click()
        } else {
            val bounds = obj.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
        Thread.sleep(600)
    }

    private fun grantAll(uiAutomation: UiAutomation, pm: PackageManager, pkg: String) {
        val info = try {
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $pkg not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL) {
            try {
                uiAutomation.executeShellCommand(command.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 3_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT_CLASS = "android.widget.EditText"
        const val LEARN_TITLE = "Learn"
        const val SETTINGS_DESC = "Settings"
        // Bundled math_elementary.json titles (fixed content pack).
        const val COURSE_TITLE = "3rd grade math"
        const val UNIT_MULTIPLICATION = "Multiplication"
        const val LESSON_MULTIPLICATION = "What is multiplication?"
        const val VIDEO_INTRO = "Intro to multiplication"
        const val EXERCISE_GROUPS = "Practice: groups"
        const val UNIT_FRACTIONS = "Fractions"
        const val LESSON_FRACTION = "What is a fraction?"
        const val EXERCISE_FRACTIONS = "Practice: fractions"
        const val QUESTION_FRACTION_HALF = "Which fraction means one out of two equal parts?"
        const val ANSWER_HALF = "1/2"
        const val QUESTION_PIZZA_SNIPPET = "what fraction did you eat"
        const val ANSWER_QUARTER = "1/4"
        const val CHECK_BUTTON = "Check"
        const val NEXT_BUTTON = "Next"
        const val FINISH_BUTTON = "Finish"
        const val CORRECT_FEEDBACK = "Correct!"
        const val RESULTS_TITLE = "Results"
        const val SCORE_TWO_OF_TWO = "2 / 2"
        // Parent gate (ParentGatePage / strings.xml).
        const val GATE_TITLE = "Grown-ups only"
        const val PARENT_TITLE = "Parent settings"
        const val NEW_PIN_LABEL = "New PIN"
        const val SAVE_BUTTON = "Save"
        const val ENTER_BUTTON = "Enter"
        const val INCORRECT_PIN = "Incorrect PIN"
        const val CORRECT_PIN = "2468"
        const val WRONG_PIN = "9999"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
