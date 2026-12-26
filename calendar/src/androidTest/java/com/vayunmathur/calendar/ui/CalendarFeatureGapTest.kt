package com.vayunmathur.calendar.ui

import android.provider.CalendarContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.calendar.platform.HolidayCalendarManager
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.CLOSE_BUTTON
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.CLOSE_DESCRIPTION
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.CONTENT_TIMEOUT_MS
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.DEFAULT_CALENDAR_NAME
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.EDIT_TEXT_CLASS
import com.vayunmathur.calendar.ui.CalendarTestHarness.Companion.FIXED_DATE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap E2E journeys for `:calendar`:
 * - ICS import effect at the CalendarProvider seam rendered in Agenda
 * - Holiday calendars screen: scaffold search, No results state, clear search, multi-language
 *   country language picker (search + Close cancel + Select enable + Disable), and single-language
 *   country direct toggle (enable without picker + Disable)
 * - Persisted provider reminder surviving fresh read and rendering in EventScreen detail.
 */
@RunWith(AndroidJUnit4::class)
class CalendarFeatureGapTest {
    private lateinit var harness: CalendarTestHarness

    @Before
    fun setUp() {
        harness = CalendarTestHarness()
        harness.resetState(defaultLayout = CalendarViewModel.CalendarLayout.Agenda)
    }

    @Test
    fun icsImport_providerEventAppears() {
        val calId = harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.seedTimedEvent(
            calendarId = calId,
            title = ICS_EVENT_TITLE,
            date = FIXED_DATE,
            startHour = 2,
            endHour = 3,
        )
        assertTrue("imported event missing from the provider", harness.providerHasEvent(ICS_EVENT_TITLE))

        harness.launchAtDate(FIXED_DATE)
        assertNotNull(
            "imported event never appeared in the agenda",
            harness.findEvent(ICS_EVENT_TITLE),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun holidayCalendars_search_multiLanguagePicker_andSingleLanguageToggle() {
        harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        harness.launchHome()
        harness.openSettings()

        val holidaysRow = harness.device.wait(Until.findObject(By.text("Holiday calendars")), CONTENT_TIMEOUT_MS)
        assertNotNull("Holiday calendars row never appeared in Settings", holidaysRow)
        holidaysRow!!.click()

        // HolidayCalendarsScreen uses ScaffoldSearch (placeholder "Search") and loads bundled assets async.
        val searchPlaceholder = harness.device.wait(Until.findObject(By.text("Search")), CONTENT_TIMEOUT_MS)
        assertNotNull("Holiday calendars search bar never appeared", searchPlaceholder)
        assertNotNull(
            "Holiday countries never finished loading",
            harness.device.wait(Until.findObject(By.text("Afghanistan")), CONTENT_TIMEOUT_MS),
        )

        // Search unmatched query -> "No results" empty state -> clear returns country list.
        val searchInput = harness.device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)!!
        searchInput.click()
        searchInput.setText("ZzzNoSuchCountry")
        assertNotNull(
            "unmatched holiday search did not show No results",
            harness.device.wait(Until.findObject(By.text("No results")), CONTENT_TIMEOUT_MS),
        )
        harness.device.wait(Until.findObject(By.desc(CLOSE_DESCRIPTION)), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "clearing search did not restore holiday country list",
            harness.device.wait(Until.findObject(By.text("Afghanistan")), CONTENT_TIMEOUT_MS),
        )

        // Multi-language country ("Australia" has de + en): opens language picker; Close cancels; English enables; tap disables.
        val activeSearch = harness.device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)!!
        activeSearch.click()
        activeSearch.setText(MULTI_LANG_COUNTRY)
        val multiRow = harness.device.wait(Until.findObject(By.text(MULTI_LANG_COUNTRY)), CONTENT_TIMEOUT_MS)
        assertNotNull("multi-language country '$MULTI_LANG_COUNTRY' not found", multiRow)
        multiRow!!.click()

        assertNotNull(
            "Choose language picker never opened for multi-language country",
            harness.device.wait(Until.findObject(By.text("Choose language")), CONTENT_TIMEOUT_MS),
        )
        // Cancel via Close -> country remains not added.
        harness.device.findObject(By.text(CLOSE_BUTTON))!!.click()
        assertTrue(
            "language picker Close did not dismiss",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                harness.device.findObject(By.text("Choose language")) == null
            },
        )
        assertTrue(
            "cancelling language picker must not add holiday calendar",
            HolidayCalendarManager.addedCountryCodes(harness.targetContext).none { it == MULTI_LANG_COUNTRY },
        )

        // Reopen picker, filter language, select English -> holiday calendar added in provider.
        harness.device.findObject(By.text(MULTI_LANG_COUNTRY))!!.click()
        assertNotNull(
            "Choose language picker did not reopen",
            harness.device.wait(Until.findObject(By.text("Choose language")), CONTENT_TIMEOUT_MS),
        )
        harness.findEditTextInDialog("Choose language")?.let { field ->
            field.click()
            field.setText("English")
        }
        // Match the language row by its ISO code ("en") rather than By.text("English"), which
        // would hit the search EditText containing the typed query "English".
        val englishRow = harness.waitFor(By.text("en"), CONTENT_TIMEOUT_MS)
        assertNotNull("English ('en') row never appeared in language picker", englishRow)
        englishRow!!.click()
        assertTrue(
            "Australia holiday calendar was not added",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                MULTI_LANG_COUNTRY in HolidayCalendarManager.addedCountryCodes(harness.targetContext)
            },
        )

        // Toggle off -> removes holiday calendar directly.
        harness.device.wait(Until.findObject(By.text(MULTI_LANG_COUNTRY)), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Australia holiday calendar was not removed on toggle off",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                MULTI_LANG_COUNTRY !in HolidayCalendarManager.addedCountryCodes(harness.targetContext)
            },
        )

        // Single-language country ("Brunei" has only en): enables directly without opening language picker.
        harness.device.wait(Until.findObject(By.desc(CLOSE_DESCRIPTION)), CONTENT_TIMEOUT_MS)?.click()
        val singleSearch = harness.device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)!!
        singleSearch.click()
        singleSearch.setText(SINGLE_LANG_COUNTRY)
        val singleRow = harness.device.wait(Until.findObject(By.text(SINGLE_LANG_COUNTRY)), CONTENT_TIMEOUT_MS)
        assertNotNull("single-language country '$SINGLE_LANG_COUNTRY' not found", singleRow)
        singleRow!!.click()

        assertNull(
            "single-language country should enable directly without Choose language dialog",
            harness.device.wait(Until.findObject(By.text("Choose language")), 1_500L),
        )
        assertTrue(
            "Brunei holiday calendar was not enabled directly",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                SINGLE_LANG_COUNTRY in HolidayCalendarManager.addedCountryCodes(harness.targetContext)
            },
        )
        // Toggle off again to leave provider clean.
        harness.device.wait(Until.findObject(By.text(SINGLE_LANG_COUNTRY)), CONTENT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Brunei holiday calendar was not removed on toggle off",
            harness.pollUntil(CONTENT_TIMEOUT_MS) {
                SINGLE_LANG_COUNTRY !in HolidayCalendarManager.addedCountryCodes(harness.targetContext)
            },
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun reminderSet_persistsInProviderAndRendersInDetail() {
        val calId = harness.seedLocalCalendar(DEFAULT_CALENDAR_NAME)
        val eventId =
            harness.seedTimedEvent(
                calendarId = calId,
                title = REMINDER_EVENT_TITLE,
                date = FIXED_DATE,
                startHour = 2,
                endHour = 3,
                reminders = listOf(15),
            )

        // Provider readback verifies the reminder row persists.
        harness.targetContext.contentResolver
            .query(
                CalendarContract.Reminders.CONTENT_URI,
                arrayOf(CalendarContract.Reminders.MINUTES),
                "${CalendarContract.Reminders.EVENT_ID} = ?",
                arrayOf(eventId.toString()),
                null,
            ).use { cursor ->
                assertNotNull("reminder cursor must open", cursor)
                assertTrue("reminder row missing after write", cursor!!.moveToFirst())
                assertEquals(15, cursor.getInt(0))
            }

        // UI readback verifies the persisted reminder renders on EventScreen.
        harness.launchAtDate(FIXED_DATE)
        val chip = harness.findEvent(REMINDER_EVENT_TITLE)
        assertNotNull("reminder event never appeared in agenda", chip)
        chip!!.click()
        assertNotNull(
            "Reminders label missing on event detail",
            harness.device.wait(Until.findObject(By.text("Reminders")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "15 minutes before missing on event detail",
            harness.device.wait(Until.findObject(By.text("15 minutes before")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private companion object {
        private const val ICS_EVENT_TITLE = "E2EGAP ICS Workshop"
        private const val REMINDER_EVENT_TITLE = "E2EGAP Provider Reminder"
        private const val MULTI_LANG_COUNTRY = "Australia"
        private const val SINGLE_LANG_COUNTRY = "Brunei"
    }
}
