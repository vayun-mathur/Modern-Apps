package com.vayunmathur.calendar.ui

import android.content.Intent
import android.provider.CalendarContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.CANCEL_BUTTON
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.CLOSE_BUTTON
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.CONTENT_TIMEOUT_MS
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.DEFAULT_CALENDAR_NAME
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.FIXED_DATE
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.LOCATION_LABEL
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.OK_BUTTON
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.SHORT_TIMEOUT_MS
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.TITLE_LABEL
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E journeys for creating events:
 * - save vs cancel/back discard
 * - all-day toggle (hides/restores time & timezone controls) and persistence
 * - start/end date & time picker dialogs (Cancel & Confirm)
 * - calendar picker dialog (Close & Select) and timezone picker search (No results, Close & Select)
 * - external `ACTION_INSERT` intent prefilling the editor.
 */
@RunWith(AndroidJUnit4::class)
class CalendarCreateTest {
    private lateinit var harness: CalendarTestHarness

    @Before
    fun setUp() {
        harness = CalendarTestHarness()
        harness.resetState(defaultLayout = CalendarViewModel.CalendarLayout.Agenda)
    }

    @Test
    fun createEvent_save_showsInAgendaAndDetail() {
        harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.launchHome()

        harness.openAddEvent()
        harness.setLabeledField(TITLE_LABEL, EVENT_TITLE)
        harness.setLabeledField(LOCATION_LABEL, EVENT_LOCATION)
        harness.clickSave()

        val saved = harness.findEvent(EVENT_TITLE)
        assertNotNull("created event never appeared in agenda", saved)
        assertTrue("created event missing from provider", harness.providerHasEvent(EVENT_TITLE))

        saved!!.click()
        assertNotNull(
            "saved location never appeared on event detail",
            harness.device.wait(Until.findObject(By.text(EVENT_LOCATION)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun createEvent_cancelBack_doesNotSaveEvent() {
        harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.launchHome()

        harness.openAddEvent()
        harness.setLabeledField(TITLE_LABEL, CANCELED_TITLE)
        harness.clickBack()

        assertNotNull(
            "cancelling create did not return to calendar home",
            harness.device.wait(Until.findObject(By.desc(CalendarTestHarness.ADD_DESCRIPTION)), CONTENT_TIMEOUT_MS),
        )
        assertFalse("canceled draft event must not be saved in provider", harness.providerHasEvent(CANCELED_TITLE))
        assertNull("canceled draft event must not appear in agenda", harness.device.findObject(By.text(CANCELED_TITLE)))
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun createAllDayEvent_toggleSwitch_hidesTimeAndTimezone_andSaves() {
        harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.launchHome()

        harness.openAddEvent()
        harness.setLabeledField(TITLE_LABEL, ALL_DAY_TITLE)

        // Timed mode shows start/end time and timezone.
        assertNotNull(
            "Start time row missing before All-day toggle",
            harness.scrollUntilVisible(By.descContains("Start time:")),
        )
        assertNotNull(
            "Timezone row missing before All-day toggle",
            harness.scrollUntilVisible(By.descContains("Timezone:")),
        )

        // Toggle All-day ON -> time & timezone controls hide.
        harness.scrollUp()
        harness.toggleAllDaySwitch()
        assertTrue(
            "Start time row should hide when All-day is enabled",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.descContains("Start time:")) == null &&
                    harness.device.findObject(By.descContains("Timezone:")) == null
            },
        )

        // Toggle All-day OFF -> time & timezone controls reappear.
        harness.toggleAllDaySwitch()
        assertTrue(
            "Start time row should reappear when All-day is disabled",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.descContains("Start time:")) != null
            },
        )

        // Toggle All-day ON again and save.
        harness.toggleAllDaySwitch()
        assertTrue(
            "All-day switch did not hide time before save",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.descContains("Start time:")) == null
            },
        )
        harness.clickSave()

        assertNotNull("all-day event never appeared in agenda", harness.findEvent(ALL_DAY_TITLE))
        assertEquals("event must persist with ALL_DAY=1", 1, harness.providerEventAllDay(ALL_DAY_TITLE))
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun createEvent_dateAndTimePickers_cancelAndConfirm() {
        harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.launchHome()
        harness.openAddEvent()

        // Start date picker: Cancel then OK.
        harness.scrollUntilVisible(By.descContains("Start date:"))!!.click()
        val cancelDate = harness.device.wait(Until.findObject(By.text(CANCEL_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("Start date picker Cancel button missing", cancelDate)
        cancelDate!!.click()
        assertNotNull(
            "did not return to editor after Start date Cancel",
            harness.device.wait(Until.findObject(By.descContains("Start date:")), CONTENT_TIMEOUT_MS),
        )

        harness.device.findObject(By.descContains("Start date:"))!!.click()
        val okDate = harness.device.wait(Until.findObject(By.text(OK_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("Start date picker OK button missing", okDate)
        okDate!!.click()
        assertNotNull(
            "did not return to editor after Start date OK",
            harness.device.wait(Until.findObject(By.descContains("Start date:")), CONTENT_TIMEOUT_MS),
        )

        // Start time picker: Cancel then OK.
        harness.device.findObject(By.descContains("Start time:"))!!.click()
        assertNotNull(
            "Start time picker title missing",
            harness.device.wait(Until.findObject(By.text("Select time")), CONTENT_TIMEOUT_MS),
        )
        harness.device.findObject(By.text(CANCEL_BUTTON))!!.click()
        assertNotNull(
            "did not return to editor after Start time Cancel",
            harness.device.wait(Until.findObject(By.descContains("Start time:")), CONTENT_TIMEOUT_MS),
        )

        harness.device.findObject(By.descContains("Start time:"))!!.click()
        assertNotNull(
            "Start time picker did not reopen",
            harness.device.wait(Until.findObject(By.text("Select time")), CONTENT_TIMEOUT_MS),
        )
        harness.device.findObject(By.text(OK_BUTTON))!!.click()
        assertNotNull(
            "did not return to editor after Start time OK",
            harness.device.wait(Until.findObject(By.descContains("Start time:")), CONTENT_TIMEOUT_MS),
        )

        // End date & End time pickers: Cancel.
        harness.scrollUntilVisible(By.descContains("End date:"))!!.click()
        harness.device.wait(Until.findObject(By.text(CANCEL_BUTTON)), CONTENT_TIMEOUT_MS)!!.click()
        harness.scrollUntilVisible(By.descContains("End time:"))!!.click()
        assertNotNull(
            "End time picker title missing",
            harness.device.wait(Until.findObject(By.text("Select time")), CONTENT_TIMEOUT_MS),
        )
        harness.device.findObject(By.text(CANCEL_BUTTON))!!.click()

        harness.clickBack()
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun createEvent_calendarPickerAndTimezoneSearch_cancelAndSelect() {
        harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        val secondaryCalId = harness.seedLocalCalendar(SECONDARY_CALENDAR_NAME)
        harness.launchHome()

        harness.openAddEvent()
        harness.setLabeledField(TITLE_LABEL, PICKERS_EVENT_TITLE)

        // Calendar picker: Close (cancel), then select secondary calendar.
        val calRow = harness.device.wait(Until.findObject(By.text(DEFAULT_CALENDAR_NAME)), CONTENT_TIMEOUT_MS)
        assertNotNull("calendar selector row never appeared in new-event editor", calRow)
        calRow!!.click()
        assertNotNull(
            "Choose calendar dialog never opened",
            harness.device.wait(Until.findObject(By.text("Choose calendar")), CONTENT_TIMEOUT_MS),
        )
        harness.device.findObject(By.text(CLOSE_BUTTON))!!.click()
        assertTrue(
            "calendar picker Close must keep default calendar",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.text("Choose calendar")) == null &&
                    harness.device.findObject(By.text(DEFAULT_CALENDAR_NAME)) != null
            },
        )

        harness.device.findObject(By.text(DEFAULT_CALENDAR_NAME))!!.click()
        val secondaryOption =
            harness.device.wait(
                Until.findObject(By.text(SECONDARY_CALENDAR_NAME)),
                CONTENT_TIMEOUT_MS,
            )
        assertNotNull("secondary calendar missing from picker", secondaryOption)
        secondaryOption!!.click()
        assertTrue(
            "editor did not update to selected calendar '$SECONDARY_CALENDAR_NAME'",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.text("Choose calendar")) == null &&
                    harness.device.findObject(By.text(SECONDARY_CALENDAR_NAME)) != null
            },
        )

        // Timezone picker: search unmatched ("No results"), search "Tokyo", select "Asia/Tokyo", then Close test.
        val tzRow = harness.scrollUntilVisible(By.descContains("Timezone:"))
        assertNotNull("Timezone row never appeared in editor", tzRow)
        tzRow!!.click()
        assertNotNull(
            "Choose timezone dialog never opened",
            harness.device.wait(Until.findObject(By.text("Choose timezone")), CONTENT_TIMEOUT_MS),
        )
        val searchField = harness.findEditTextInDialog("Choose timezone")
        assertNotNull("timezone search field missing", searchField)
        searchField!!.click()
        searchField.setText("ZzzNoSuchZone")
        assertNotNull(
            "timezone search unmatched query did not show No results",
            harness.device.wait(Until.findObject(By.text("No results")), CONTENT_TIMEOUT_MS),
        )

        searchField.setText("Tokyo")
        val tokyoOption = harness.device.wait(Until.findObject(By.text("Asia/Tokyo")), CONTENT_TIMEOUT_MS)
        assertNotNull("Asia/Tokyo never appeared in filtered timezone list", tokyoOption)
        tokyoOption!!.click()
        assertTrue(
            "editor did not update timezone to Asia/Tokyo",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.text("Choose timezone")) == null &&
                    harness.device.findObject(By.desc("Timezone: Asia/Tokyo")) != null
            },
        )

        // Reopen timezone picker and Close without changing selection.
        harness.device.findObject(By.desc("Timezone: Asia/Tokyo"))!!.click()
        assertNotNull(
            "Choose timezone dialog did not reopen",
            harness.device.wait(Until.findObject(By.text("Choose timezone")), CONTENT_TIMEOUT_MS),
        )
        harness.device.findObject(By.text(CLOSE_BUTTON))!!.click()
        assertNotNull(
            "timezone changed after Close",
            harness.device.wait(Until.findObject(By.desc("Timezone: Asia/Tokyo")), SHORT_TIMEOUT_MS),
        )

        harness.clickSave()
        assertTrue(
            "event never persisted to provider",
            harness.pollUntil(CONTENT_TIMEOUT_MS) { harness.providerHasEvent(PICKERS_EVENT_TITLE) },
        )
        assertEquals(secondaryCalId, harness.providerEventCalendarId(PICKERS_EVENT_TITLE))
        assertEquals("Asia/Tokyo", harness.providerEventTimezone(PICKERS_EVENT_TITLE))
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun insertIntent_prefillsEditor_andSavesToProvider() {
        harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        val zone = TimeZone.currentSystemDefault()
        val beginMs = FIXED_DATE.atTime(9, 0).toInstant(zone).toEpochMilliseconds()
        val endMs = FIXED_DATE.atTime(10, 0).toInstant(zone).toEpochMilliseconds()
        val intent =
            Intent(Intent.ACTION_INSERT).apply {
                setPackage(harness.packageName)
                type = "vnd.android.cursor.dir/event"
                putExtra(CalendarContract.Events.TITLE, INSERT_INTENT_TITLE)
                putExtra(CalendarContract.Events.EVENT_LOCATION, INSERT_INTENT_LOCATION)
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, beginMs)
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMs)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        harness.targetContext.startActivity(intent)

        assertNotNull(
            "ACTION_INSERT did not open editor with prefilled title",
            harness.device.wait(Until.findObject(By.text(INSERT_INTENT_TITLE)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "ACTION_INSERT did not prefill location",
            harness.scrollUntilVisible(By.text(INSERT_INTENT_LOCATION)),
        )
        harness.clickSave()
        assertTrue(
            "ACTION_INSERT event did not persist in provider",
            harness.pollUntil(CONTENT_TIMEOUT_MS) { harness.providerHasEvent(INSERT_INTENT_TITLE) },
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val EVENT_TITLE = "Journey Standup Alpha"
        private const val EVENT_LOCATION = "Conference Room B"
        private const val CANCELED_TITLE = "Journey Canceled Draft"
        private const val ALL_DAY_TITLE = "Journey All Day Summit"
        private const val SECONDARY_CALENDAR_NAME = "Work Secondary"
        private const val PICKERS_EVENT_TITLE = "Journey Tokyo Sync"
        private const val INSERT_INTENT_TITLE = "Intent Prefilled Review"
        private const val INSERT_INTENT_LOCATION = "Main Auditorium"
    }
}
