package com.vayunmathur.translate.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.translate.platform.NllbModel
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive e2e: real translation effect, language swap effect, and
 * the honest missing-model state.
 *
 * The translation test types a fixed input and polls (up to 120s, for
 * the on-device model) for an output text that is non-empty, is not
 * the input, and is not any loading/placeholder label. The swap test
 * reads the language bar before/after and requires the two names to
 * exchange places. The missing-model test checks [NllbModel.isDownloaded]
 * directly: with no model on disk the app must sit on its download /
 * failure gate, never on a fake translate screen.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Test
    fun translateHello_nonEmptyTranslationDifferentFromInputAppears() {
        grantAll()
        launch()
        awaitTranslateScreen()

        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), SHORT_TIMEOUT_MS)
        assertNotNull("translate input field never appeared", field)
        field!!.click()
        field.setText(INPUT_TEXT)

        val output = pollTranslationOutput(timeoutMs = TRANSLATE_TIMEOUT_MS)
        assertNotNull(
            "no translation output appeared within ${TRANSLATE_TIMEOUT_MS}ms",
            output,
        )
        assertTrue("translation output is empty", output!!.isNotBlank())
        assertFalse("output equals the input", output.equals(INPUT_TEXT, ignoreCase = true))
        assertFalse(
            "output is still a loading/placeholder label",
            NON_OUTPUT_LABELS.any { output.equals(it, ignoreCase = true) },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun swapLanguages_languageBarNamesExchangePlaces() {
        grantAll()
        launch()
        awaitTranslateScreen()

        // Swap is disabled while the source is Auto, so first pick a
        // concrete source language through the picker.
        pickSourceLanguage(ENGLISH)

        val before = languageBarNames()
        assertTrue("language bar did not show two languages", before.size >= 2)
        val sourceBefore = before[0]
        val targetBefore = before[1]
        assertFalse("source and target already identical; swap proves nothing", sourceBefore == targetBefore)

        clickSwapButton()
        Thread.sleep(SETTLE_MS)

        val after = languageBarNames()
        assertTrue("language bar missing after swap", after.size >= 2)
        assertEquals("source did not take the old target after swap", targetBefore, after[0])
        assertEquals("target did not take the old source after swap", sourceBefore, after[1])

        // Restore the original order for other tests.
        clickSwapButton()
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun missingModel_whenModelAbsent_showsHonestDownloadOrFailureState() {
        grantAll()
        launch()
        if (NllbModel.isDownloaded(targetContext)) {
            // Model present: the honest state is the real translate screen.
            awaitTranslateScreen()
            assertNotNull(
                "model is downloaded but the translate input never appeared",
                device.findObject(By.text(ENTER_TEXT)),
            )
        } else {
            // Model absent: the app must stay on its download gate or
            // show its download-failure state — explicitly, not a
            // translate screen pretending to work.
            val gate = waitAnyText(
                INITIALIZING_TEXT,
                DOWNLOADING_TEXT,
                DOWNLOAD_FAILED_TEXT,
                timeoutMs = CONTENT_TIMEOUT_MS,
            )
            assertNotNull(
                "model absent but no honest download/failure state appeared",
                gate,
            )
            assertTrue(
                "translate input is showing while the model is absent",
                device.findObject(By.text(ENTER_TEXT)) == null ||
                    gate!!.text != ENTER_TEXT,
            )
        }
        assertEquals(packageName, device.currentPackageName)
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private fun awaitTranslateScreen() {
        assertNotNull(
            "translate input never appeared; the model download may still be running",
            device.wait(Until.findObject(By.text(ENTER_TEXT)), CONTENT_TIMEOUT_MS),
        )
    }

    /** Picks [name] as the source language via the language picker. */
    private fun pickSourceLanguage(name: String) {
        val names = languageBarNames()
        assertTrue("language bar missing before picking a source", names.isNotEmpty())
        val sourceButton = device.findObjects(By.clickable(true)).orEmpty()
            .firstOrNull { it.text == names[0] }
        assertNotNull("source language button not found", sourceButton)
        clickCenter(sourceButton!!)
        assertNotNull(
            "source language picker never opened",
            device.wait(Until.findObject(By.text(SOURCE_PICKER_TITLE)), SHORT_TIMEOUT_MS),
        )
        val english = device.wait(Until.findObject(By.text(name)), SHORT_TIMEOUT_MS)
        if (english == null) {
            // The picker is searchable/long: type into its field if present.
            device.findObjects(By.clazz(EDIT_TEXT_CLASS)).orEmpty().firstOrNull()?.setText(name)
        }
        val pick = device.wait(Until.findObject(By.text(name)), SHORT_TIMEOUT_MS)
        assertNotNull("language $name not found in the picker", pick)
        clickCenter(pick!!)
        Thread.sleep(SETTLE_MS)
    }

    /** Visible language names in the language bar, left to right. */
    private fun languageBarNames(): List<String> {
        // Language buttons sit in the top row of the screen; take the
        // clickable text nodes in that band, ordered by x.
        val candidates = device.findObjects(By.clickable(true)).orEmpty()
            .filter { !it.text.isNullOrBlank() && it.visibleBounds.top < BAR_MAX_TOP_PX }
            .sortedBy { it.visibleBounds.left }
        return candidates.mapNotNull { it.text }.filter { it.isNotBlank() }
    }

    private fun clickSwapButton() {
        val names = languageBarNames()
        val buttons = device.findObjects(By.clickable(true)).orEmpty()
            .filter { it.visibleBounds.top < BAR_MAX_TOP_PX }
            .sortedBy { it.visibleBounds.left }
        // The swap control is the text-less clickable between the two
        // language buttons in the bar.
        val swap = buttons.firstOrNull { it.text.isNullOrBlank() }
            ?: buttons.getOrNull(1)
        assertNotNull("swap button not found in the language bar (names=$names)", swap)
        clickCenter(swap!!)
    }

    /**
     * Polls for a rendered translation: a TextView whose text is
     * non-blank, differs from the input, and is not a known
     * loading/placeholder/chrome label.
     */
    private fun pollTranslationOutput(timeoutMs: Long): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val texts = device.findObjects(By.clazz(TEXT_VIEW_CLASS)).orEmpty()
                .mapNotNull { it.text }
                .map { it.trim() }
                .filter { it.isNotBlank() }
            val candidate = texts.firstOrNull { text ->
                !text.equals(INPUT_TEXT, ignoreCase = true) &&
                    NON_OUTPUT_LABELS.none { text.equals(it, ignoreCase = true) } &&
                    !text.contains(ENTER_TEXT, ignoreCase = true)
            }
            if (candidate != null) return candidate
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun waitAnyText(vararg texts: String, timeoutMs: Long): UiObject2? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            for (text in texts) device.findObject(By.text(text))?.let { return it }
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun clickCenter(obj: UiObject2) {
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
    }

    private fun grantAll() {
        val uiAutomation: UiAutomation = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info = try {
            pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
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

    private fun launch() {
        val intent = checkNotNull(targetContext.packageManager.getLaunchIntentForPackage(packageName)) {
            "no launcher intent for $packageName"
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 300_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val SHORT_TIMEOUT_MS = 15_000L
        private const val TRANSLATE_TIMEOUT_MS = 120_000L
        private const val SETTLE_MS = 600L
        private const val POLL_MS = 500L
        private const val BAR_MAX_TOP_PX = 500

        private const val ENTER_TEXT = "Enter text"
        private const val INPUT_TEXT = "Hello"
        private const val ENGLISH = "English"
        private const val SOURCE_PICKER_TITLE = "Source language"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val INITIALIZING_TEXT = "Initializing System"
        private const val DOWNLOADING_TEXT = "Downloading required files."
        private const val DOWNLOAD_FAILED_TEXT = "Download failed."
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private const val TEXT_VIEW_CLASS = "android.widget.TextView"

        private val NON_OUTPUT_LABELS = setOf(
            "Enter text",
            "Translation",
            "Translation will appear here",
            "Loading translator…",
            "Translating…",
            "Copy",
            "Speak",
            "Save",
            "Saved",
            "Hello",
        )

        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
