package com.vayunmathur.keyboard.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.keyboard.data.KeyboardPrefs
import com.vayunmathur.keyboard.data.KeyboardSettings
import com.vayunmathur.keyboard.domain.KeyboardLayouts
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect-based E2E coverage for `SetupScreen` and `KeyboardPrefs`:
 * status card active/inactive states, system setup/picker/language shortcuts, all 8
 * settings switches + persistence across relaunch, conditional clipboard clear row +
 * wipe counter + transient confirmation reset, key-height slider persistence, and
 * non-English layout dictionary note.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    @Before
    fun setUp() {
        KeyboardE2eHarness.resetDefaults()
    }

    @After
    fun tearDown() {
        KeyboardE2eHarness.resetDefaults()
    }

    @Test
    fun setupStatusCard_reflectsEnabledAndSelectedStates() {
        val device = KeyboardE2eHarness.device()
        val pkg = KeyboardE2eHarness.packageName()
        if (!KeyboardE2eHarness.currentDefaultIme().contains(pkg)) {
            KeyboardE2eHarness.launch(device)
            assertTrue(
                "expected at least one inactive status row before selecting IME",
                device.findObjects(By.desc("Not active")).isNotEmpty(),
            )
        }
        KeyboardE2eHarness.withSelectedIme(device) {
            KeyboardE2eHarness.launch(device)
            assertNotNull(
                "enabled status row missing",
                KeyboardE2eHarness.waitFor(device, By.text("Enabled in system settings")),
            )
            assertNotNull(
                "selected status row missing",
                KeyboardE2eHarness.waitFor(device, By.text("Selected as active keyboard")),
            )
            val activeCount = device.findObjects(By.desc("Active")).size
            assertTrue(
                "expected both status rows active when IME is enabled & selected, saw $activeCount",
                activeCount >= 2,
            )
            assertEquals(0, device.findObjects(By.desc("Not active")).size)
        }
    }

    @Test
    fun setupActionButtons_openSystemSurfacesAndReturnCleanly() {
        val device = KeyboardE2eHarness.device()
        val pkg = KeyboardE2eHarness.packageName()
        KeyboardE2eHarness.launch(device)

        val chooseBtn = KeyboardE2eHarness.scrollToText(device, "Choose keyboard")
        assertNotNull("Choose keyboard button missing", chooseBtn)
        chooseBtn!!.click()
        SystemClock.sleep(700L)
        KeyboardE2eHarness.returnToApp(device)
        assertEquals(pkg, device.currentPackageName)
        assertNotNull(
            "setup screen missing after dismissing input-method picker",
            KeyboardE2eHarness.waitFor(device, By.text("Enable keyboard")),
        )

        val enableBtn = KeyboardE2eHarness.scrollToText(device, "Enable keyboard")
        assertNotNull("Enable keyboard button missing", enableBtn)
        enableBtn!!.click()
        SystemClock.sleep(700L)
        KeyboardE2eHarness.returnToApp(device)
        assertEquals(pkg, device.currentPackageName)
        assertNotNull(
            "setup screen missing after returning from system IME settings",
            KeyboardE2eHarness.waitFor(device, By.text("Enable keyboard")),
        )

        val languagesBtn = KeyboardE2eHarness.scrollToText(device, "Keyboard languages")
        assertNotNull("Keyboard languages button missing", languagesBtn)
        languagesBtn!!.click()
        SystemClock.sleep(700L)
        KeyboardE2eHarness.returnToApp(device)
        assertEquals(pkg, device.currentPackageName)
        assertNotNull(
            "setup screen missing after returning from keyboard languages settings",
            KeyboardE2eHarness.waitFor(device, By.text("Enable keyboard")),
        )
    }

    @Test
    fun settingsTogglesPersist() {
        val device = KeyboardE2eHarness.device()
        KeyboardE2eHarness.launch(device)

        val expectedDefaults =
            linkedMapOf(
                "Haptic feedback" to true,
                "Key sound" to false,
                "Auto-capitalize" to true,
                "Double-space inserts period" to true,
                "Show suggestions" to true,
                "Auto-correct" to false,
                "Number row" to true,
                "Clipboard history" to true,
            )

        val flippedStates = LinkedHashMap<String, Boolean>()
        for ((label, defaultChecked) in expectedDefaults) {
            assertEquals(
                "default state mismatch for '$label'",
                defaultChecked,
                KeyboardE2eHarness.isSwitchChecked(device, label),
            )
            val updated = KeyboardE2eHarness.toggleSwitch(device, label)
            assertEquals("toggled state mismatch for '$label'", !defaultChecked, updated)
            flippedStates[label] = updated
        }

        // Turning Clipboard history off hides the conditional Clear clipboard history row.
        assertTrue(
            "Clear clipboard history should hide when Clipboard history is off",
            KeyboardE2eHarness.waitCondition {
                !device.hasObject(By.text("Clear clipboard history"))
            },
        )

        // Relaunch and confirm every single toggle persisted across process/task recreation.
        KeyboardE2eHarness.relaunch(device)
        for ((label, expectedAfterFlip) in flippedStates) {
            assertEquals(
                "persisted state mismatch after relaunch for '$label'",
                expectedAfterFlip,
                KeyboardE2eHarness.isSwitchChecked(device, label),
            )
        }
        assertNull(
            "Clear clipboard history must stay hidden after relaunch while Clipboard history is off",
            device.findObject(By.text("Clear clipboard history")),
        )

        // Re-enabling Clipboard history restores Clear clipboard history immediately.
        assertTrue(KeyboardE2eHarness.toggleSwitch(device, "Clipboard history"))
        assertNotNull(
            "Clear clipboard history should reappear when Clipboard history is re-enabled",
            KeyboardE2eHarness.scrollToText(device, "Clear clipboard history"),
        )
    }

    @Test
    fun clearClipboardHistory_showsConfirmationBumpsWipeAndResetsOnRelaunch() {
        val device = KeyboardE2eHarness.device()
        val ds = KeyboardPrefs.openDataStore(KeyboardE2eHarness.targetContext())
        val wipeBefore = runBlocking { ds.getLongAwait(KeyboardSettings.Keys.CLIPS_WIPE) ?: 0L }

        KeyboardE2eHarness.launch(device)

        val clearRow = KeyboardE2eHarness.scrollToText(device, "Clear clipboard history")
        assertNotNull("Clear clipboard history row missing", clearRow)
        assertNull(
            "Cleared confirmation should not appear before tapping Clear clipboard history",
            device.findObject(By.text("Cleared")),
        )

        clearRow!!.click()
        assertNotNull(
            "Cleared confirmation did not appear after tapping Clear clipboard history",
            KeyboardE2eHarness.waitFor(device, By.text("Cleared"), KeyboardE2eHarness.SHORT_TIMEOUT_MS),
        )

        val bumped =
            KeyboardE2eHarness.waitCondition(KeyboardE2eHarness.SHORT_TIMEOUT_MS) {
                val current = runBlocking { ds.getLongAwait(KeyboardSettings.Keys.CLIPS_WIPE) ?: 0L }
                current == wipeBefore + 1L
            }
        assertTrue("CLIPS_WIPE counter did not increment after tapping Clear clipboard history", bumped)

        // Transient confirmation clears on ON_RESUME / relaunch.
        KeyboardE2eHarness.relaunch(device)
        assertNotNull(
            "Clear clipboard history missing after relaunch",
            KeyboardE2eHarness.scrollToText(device, "Clear clipboard history"),
        )
        assertNull(
            "Cleared badge should reset after relaunch",
            device.findObject(By.text("Cleared")),
        )
    }

    @Test
    fun keyHeightSlider_adjustsValueAndPersistsAcrossRelaunch() {
        val device = KeyboardE2eHarness.device()
        KeyboardE2eHarness.launch(device)

        assertNotNull("Key height title missing", KeyboardE2eHarness.scrollToText(device, "Key height"))
        assertNotNull(
            "default 100% key height label missing",
            KeyboardE2eHarness.waitFor(device, By.text("100%"), KeyboardE2eHarness.SHORT_TIMEOUT_MS),
        )

        val slider =
            KeyboardE2eHarness.scrollTo(device, By.desc("Key height"))
                ?: KeyboardE2eHarness.scrollTo(device, By.clazz(KeyboardE2eHarness.SEEK_BAR_CLASS))
        assertNotNull("Key height slider missing", slider)

        val bounds = slider!!.visibleBounds
        val fromX = bounds.left + (bounds.width() * 0.45f).toInt()
        val toX = bounds.left + (bounds.width() * 0.90f).toInt()
        device.swipe(fromX, bounds.centerY(), toX, bounds.centerY(), 20)
        SystemClock.sleep(600L)

        val updatedPercent = findPercentLabel(device)
        assertNotNull("percentage label missing after dragging slider", updatedPercent)
        assertNotEquals("key height should change from default 100% after drag", "100%", updatedPercent)

        KeyboardE2eHarness.relaunch(device)
        assertNotNull("Key height title missing after relaunch", KeyboardE2eHarness.scrollToText(device, "Key height"))
        assertNotNull(
            "key height '$updatedPercent' did not persist across relaunch",
            KeyboardE2eHarness.waitFor(device, By.text(updatedPercent!!), KeyboardE2eHarness.SHORT_TIMEOUT_MS),
        )
    }

    @Test
    fun nonEnglishLayout_displaysEnglishOnlyNoteForDictionarySwitches() {
        val device = KeyboardE2eHarness.device()
        val ds = KeyboardPrefs.openDataStore(KeyboardE2eHarness.targetContext())

        // English layout: no "English layouts only" supporting note.
        KeyboardE2eHarness.launch(device)
        assertNotNull(
            "Show suggestions missing",
            KeyboardE2eHarness.scrollToText(device, "Show suggestions"),
        )
        assertNull(
            "English layout must not show 'English layouts only' note",
            device.findObject(By.text("English layouts only")),
        )

        // Switch persisted active layout to Greek ("el", englishDictionary = false).
        val greek = KeyboardLayouts.byId("el")
        assertNotNull("Greek layout 'el' must exist in catalog", greek)
        runBlocking {
            ds.setString(KeyboardSettings.Keys.ACTIVE_LAYOUT, greek!!.id)
            ds.snapshot()
        }

        KeyboardE2eHarness.relaunch(device)
        assertNotNull(
            "Show suggestions missing on non-English layout",
            KeyboardE2eHarness.scrollToText(device, "Show suggestions"),
        )
        val notes = device.findObjects(By.text("English layouts only"))
        assertTrue(
            "expected 'English layouts only' supporting text on Show suggestions & Auto-correct, saw ${notes.size}",
            notes.isNotEmpty(),
        )
    }

    private fun findPercentLabel(device: androidx.test.uiautomator.UiDevice): String? =
        device
            .findObjects(By.textContains("%"))
            .mapNotNull { it.text?.trim() }
            .firstOrNull { PERCENT_REGEX.matches(it) }

    private companion object {
        private val PERCENT_REGEX = Regex("\\d{2,3}%")
    }
}
