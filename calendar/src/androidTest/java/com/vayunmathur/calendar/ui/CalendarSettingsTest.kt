package com.vayunmathur.calendar.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.calendar.data.CalendarPrefs
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.ADD_DESCRIPTION
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.CANCEL_BUTTON
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.CONTENT_TIMEOUT_MS
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.CREATE_BUTTON
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.DEFAULT_CALENDAR_NAME
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.DELETE_BUTTON
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.DOWNLOAD_DESCRIPTION
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.FIXED_DATE
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.RENAME_BUTTON
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.SAVE_BUTTON
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.SCHEDULE_DESCRIPTION
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.SHORT_TIMEOUT_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E journeys for Settings and local calendar management:
 * - preference rows visible (`Default layout`, `Theme`, `Holiday calendars`, `Import .ics file`, `Export .ics file`)
 * - changing default layout & theme updates persisted prefs and home layout
 * - Add / Change color / Rename / Default reminders / Delete calendar dialogs (both Cancel & Confirm)
 * - toggling calendar visibility hides and restores events on the calendar home.
 */
@RunWith(AndroidJUnit4::class)
class CalendarSettingsTest {
    private lateinit var harness: CalendarTestHarness

    @Before
    fun setUp() {
        harness = CalendarTestHarness()
        harness.resetState()
    }

    @Test
    fun openSettings_preferencesVisible_changeLayoutAndTheme_backToHome() {
        harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.launchHome()
        harness.openSettings()

        assertNotNull(
            "Default layout preference never appeared",
            harness.device.wait(Until.findObject(By.text(LAYOUT_ROW)), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Theme preference never appeared",
            harness.device.wait(Until.findObject(By.text(THEME_ROW)), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Holiday calendars row never appeared",
            harness.device.wait(Until.findObject(By.text("Holiday calendars")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Import .ics file row never appeared",
            harness.device.wait(Until.findObject(By.text("Import .ics file")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Export .ics file row never appeared",
            harness.device.wait(Until.findObject(By.text("Export .ics file")), SHORT_TIMEOUT_MS),
        )

        // Change Default layout to Agenda.
        harness.device.findObject(By.text(LAYOUT_ROW))!!.click()
        harness.device.wait(Until.findObject(By.text("Agenda")), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Default layout supporting text did not update to Agenda",
            harness.pollUntil(CONTENT_TIMEOUT_MS) { harness.device.findObject(By.text("Agenda")) != null },
        )

        // Change Theme to Dark, then restore to System default.
        harness.device.findObject(By.text(THEME_ROW))!!.click()
        harness.device.wait(Until.findObject(By.text("Dark")), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Theme supporting text did not update to Dark",
            harness.pollUntil(CONTENT_TIMEOUT_MS) { harness.device.findObject(By.text("Dark")) != null },
        )
        harness.device.findObject(By.text(THEME_ROW))!!.click()
        harness.device.wait(Until.findObject(By.text("System default")), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Theme supporting text did not return to System default",
            harness.pollUntil(CONTENT_TIMEOUT_MS) { harness.device.findObject(By.text("System default")) != null },
        )

        // Navigate back to home -> must now be showing Agenda layout ("A").
        harness.clickBack()
        assertNotNull(
            "did not return to home in Agenda layout",
            harness.device.wait(Until.findObject(By.desc("Calendar view: Agenda")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull("short Agenda label 'A' missing", harness.device.findObject(By.text("A")))
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun settings_calendarCrudDialogs_cancelAndConfirm() {
        harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.launchHome()
        harness.openSettings()

        // 1. Add local calendar: Cancel, then Confirm.
        harness.device.wait(Until.findObject(By.desc(ADD_DESCRIPTION)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "New local calendar dialog never opened",
            harness.device.wait(Until.findObject(By.text("New local calendar")), CONTENT_TIMEOUT_MS),
        )
        harness.device.findObject(By.text(CANCEL_BUTTON))!!.click()
        assertTrue(
            "Add calendar dialog did not dismiss on Cancel",
            harness.pollUntil(CONTENT_TIMEOUT_MS) { harness.device.findObject(By.text("New local calendar")) == null },
        )

        harness.device.findObject(By.desc(ADD_DESCRIPTION))!!.click()
        assertNotNull(
            "New local calendar dialog did not reopen",
            harness.device.wait(Until.findObject(By.text("New local calendar")), CONTENT_TIMEOUT_MS),
        )
        val addField = harness.findEditTextInDialog("New local calendar")!!
        addField.click()
        addField.setText(ADDED_CALENDAR_NAME)
        harness.device.findObject(By.desc("Color 1 of 11"))?.click()
        harness.device.findObject(By.text(CREATE_BUTTON))!!.click()
        assertNotNull(
            "newly created calendar '$ADDED_CALENDAR_NAME' never appeared in Settings",
            harness.scrollUntilVisible(By.text(ADDED_CALENDAR_NAME)),
        )

        // 2. Change calendar color: Cancel, then Confirm swatch 7 (green 0xFF4CAF50).
        findColorButtonForCalendar(ADDED_CALENDAR_NAME).click()
        assertNotNull(
            "Calendar color dialog never opened",
            harness.device.wait(Until.findObject(By.text("Calendar color")), CONTENT_TIMEOUT_MS),
        )
        harness.device.findObject(By.text(CANCEL_BUTTON))!!.click()
        assertTrue(
            "Calendar color dialog did not dismiss on Cancel",
            harness.pollUntil(CONTENT_TIMEOUT_MS) { harness.device.findObject(By.text("Calendar color")) == null },
        )

        findColorButtonForCalendar(ADDED_CALENDAR_NAME).click()
        assertNotNull(
            "Calendar color dialog did not reopen",
            harness.waitFor(By.text("Calendar color"), CONTENT_TIMEOUT_MS),
        )
        // Swatch 7 sits past the initial visible width of the LazyRow inside AlertDialog,
        // so scroll the swatch row horizontally until "Color 7 of 11" is visible.
        var swatch7 = harness.waitFor(By.desc("Color 7 of 11"), 1_500L)
        if (swatch7 == null) {
            val anchorSwatch = harness.waitFor(By.descContains("Color "), CONTENT_TIMEOUT_MS)
            assertNotNull("color swatches never appeared", anchorSwatch)
            val rowY = anchorSwatch!!.visibleBounds.centerY()
            val startX = harness.device.displayWidth * 7 / 10
            val endX = harness.device.displayWidth * 3 / 10
            repeat(4) {
                if (swatch7 != null) return@repeat
                harness.device.swipe(startX, rowY, endX, rowY, 25)
                android.os.SystemClock.sleep(450L)
                swatch7 = harness.waitFor(By.desc("Color 7 of 11"), 1_000L)
            }
        }
        assertNotNull("Color 7 of 11 swatch never became visible", swatch7)
        // Re-fetch after LazyRow fling settles so click hits the settled swatch rather than stopping momentum.
        android.os.SystemClock.sleep(300L)
        val settledSwatch7 = harness.waitFor(By.desc("Color 7 of 11"), CONTENT_TIMEOUT_MS)!!
        settledSwatch7.click()
        android.os.SystemClock.sleep(200L)
        harness.waitFor(By.text("Change color"), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "calendar color did not update in provider",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.providerCalendarColor(ADDED_CALENDAR_NAME) == SWATCH_7_GREEN
            },
        )

        // 3. Select calendar row -> action icons appear (Download, Schedule, Edit, Delete).
        harness.scrollUntilVisible(By.text(ADDED_CALENDAR_NAME))!!.click()
        assertNotNull(
            "Export calendar icon never appeared on calendar selection",
            harness.findActionButton(DOWNLOAD_DESCRIPTION),
        )
        assertNotNull(
            "Default reminders icon never appeared on calendar selection",
            harness.findActionButton(SCHEDULE_DESCRIPTION),
        )

        // 4. Rename calendar: Cancel, then Confirm.
        harness.clickEdit()
        assertNotNull(
            "Rename calendar dialog never opened",
            harness.device.wait(Until.findObject(By.text("Rename calendar")), CONTENT_TIMEOUT_MS),
        )
        val cancelRenameField = harness.findEditTextInDialog("Rename calendar")!!
        cancelRenameField.click()
        cancelRenameField.setText("Should Not Rename")
        harness.device.findObject(By.text(CANCEL_BUTTON))!!.click()
        assertNotNull(
            "original calendar name should stay after Rename Cancel",
            harness.device.wait(Until.findObject(By.text(ADDED_CALENDAR_NAME)), CONTENT_TIMEOUT_MS),
        )

        harness.clickEdit()
        val renameField = harness.findEditTextInDialog("Rename calendar")!!
        renameField.click()
        renameField.setText(RENAMED_CALENDAR_NAME)
        harness.device.findObject(By.text(RENAME_BUTTON))!!.click()
        assertNotNull(
            "renamed calendar '$RENAMED_CALENDAR_NAME' never appeared in Settings",
            harness.scrollUntilVisible(By.text(RENAMED_CALENDAR_NAME)),
        )

        // Ensure calendar stays selected for Default reminders & Delete.
        if (harness.findActionButton(SCHEDULE_DESCRIPTION) == null) {
            harness.scrollUntilVisible(By.text(RENAMED_CALENDAR_NAME))!!.click()
        }

        // 5. Default reminders dialog: Cancel, then Save with 10 minutes before + Apply to existing events.
        harness.findActionButton(SCHEDULE_DESCRIPTION)!!.click()
        assertNotNull(
            "Default reminders dialog never opened",
            harness.device.wait(Until.findObject(By.text("Default reminders")), CONTENT_TIMEOUT_MS),
        )
        harness.device.findObject(By.text("10 minutes before"))?.click()
        harness.device.findObject(By.text(CANCEL_BUTTON))!!.click()
        val renamedId = harness.providerCalendarId(RENAMED_CALENDAR_NAME)
        assertNotNull("renamed calendar missing from provider", renamedId)
        assertTrue(
            "Cancel must not persist default reminders",
            CalendarPrefs.getDefaultReminders(harness.targetContext, renamedId!!).isEmpty(),
        )

        harness.findActionButton(SCHEDULE_DESCRIPTION)!!.click()
        assertNotNull(
            "Default reminders dialog did not reopen",
            harness.device.wait(Until.findObject(By.text("Default reminders")), CONTENT_TIMEOUT_MS),
        )
        harness.device.wait(Until.findObject(By.text("10 minutes before")), CONTENT_TIMEOUT_MS)!!.click()
        harness.device.findObject(By.text("Apply to existing events"))?.click()
        harness.device.findObject(By.text(SAVE_BUTTON))!!.click()
        assertTrue(
            "saved default reminder (10m) never persisted in CalendarPrefs",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                10 in CalendarPrefs.getDefaultReminders(harness.targetContext, renamedId)
            },
        )

        // 6. Delete calendar: Cancel, then Confirm.
        harness.clickDelete()
        assertNotNull(
            "Delete calendar dialog never opened",
            harness.device.wait(Until.findObject(By.text("Delete calendar")), CONTENT_TIMEOUT_MS),
        )
        harness.device.findObject(By.text(CANCEL_BUTTON))!!.click()
        assertNotNull(
            "calendar should remain after Delete Cancel",
            harness.device.wait(Until.findObject(By.text(RENAMED_CALENDAR_NAME)), CONTENT_TIMEOUT_MS),
        )

        harness.clickDelete()
        assertNotNull(
            "Delete calendar dialog did not reopen",
            harness.device.wait(Until.findObject(By.text("Delete calendar")), CONTENT_TIMEOUT_MS),
        )
        harness.device.findObject(By.text(DELETE_BUTTON))!!.click()
        assertTrue(
            "deleted calendar still listed in Settings",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.text(RENAMED_CALENDAR_NAME)) == null &&
                    harness.providerCalendarId(RENAMED_CALENDAR_NAME) == null
            },
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun settings_toggleCalendarVisibility_hidesAndRestoresEvents() {
        harness.resetState(defaultLayout = CalendarViewModel.CalendarLayout.Agenda)
        val toggleCalId = harness.seedLocalCalendar(TOGGLE_CALENDAR_NAME)
        harness.seedTimedEvent(
            calendarId = toggleCalId,
            title = VISIBILITY_EVENT_TITLE,
            date = FIXED_DATE,
            startHour = 2,
            endHour = 3,
        )
        harness.launchAtDate(FIXED_DATE)

        assertNotNull("visible calendar event should appear in agenda", harness.findEvent(VISIBILITY_EVENT_TITLE))

        // Hide calendar in Settings -> event must disappear from Agenda.
        harness.openSettings()
        val toggleDesc = "Show calendar $TOGGLE_CALENDAR_NAME"
        val checkbox = harness.scrollUntilVisible(By.desc(toggleDesc))
        assertNotNull("visibility checkbox '$toggleDesc' missing in Settings", checkbox)
        checkbox!!.click()
        harness.clickBack()

        assertTrue(
            "event from hidden calendar should disappear from agenda",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.text(VISIBILITY_EVENT_TITLE)) == null
            },
        )

        // Show calendar again -> event reappears in Agenda.
        harness.openSettings()
        harness.scrollUntilVisible(By.desc(toggleDesc))!!.click()
        harness.clickBack()
        assertNotNull(
            "event did not reappear after re-enabling calendar visibility",
            harness.findEvent(VISIBILITY_EVENT_TITLE),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private fun findColorButtonForCalendar(calendarName: String): UiObject2 {
        val rowText = harness.scrollUntilVisible(By.text(calendarName))
        assertNotNull("calendar row '$calendarName' not found", rowText)
        var node = rowText!!.parent
        repeat(4) {
            val current = node ?: return@repeat
            current.findObject(By.desc("Change color"))?.let { return it }
            node = current.parent
        }
        val fallback = harness.device.findObjects(By.desc("Change color")).lastOrNull()
        assertNotNull("Change color button missing for '$calendarName'", fallback)
        return fallback!!
    }

    private companion object {
        private const val LAYOUT_ROW = "Default layout"
        private const val THEME_ROW = "Theme"
        private const val ADDED_CALENDAR_NAME = "Project Alpha"
        private const val RENAMED_CALENDAR_NAME = "Project Beta"
        private const val TOGGLE_CALENDAR_NAME = "ToggleCal"
        private const val VISIBILITY_EVENT_TITLE = "Visibility Toggle Event"
        private const val SWATCH_7_GREEN = 0xFF4CAF50.toInt()
    }
}
