package com.vayunmathur.calendar

// FIXTURE RELATIVE-TIME EXCEPTION: reminder test seeds one future event relative to the scheduler's
// internal clock so the alarm arms before simulating a provider failure.

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.calendar.CalendarTestData as D
import com.vayunmathur.calendar.data.Event
import com.vayunmathur.calendar.data.Instance
import com.vayunmathur.calendar.data.ReminderMirror
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.calendar.platform.HolidayCalendarManager
import com.vayunmathur.calendar.platform.ReminderScheduler
import com.vayunmathur.calendar.ui.ImportIcsScreen
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Robolectric regression tests for provider cursors, reminders, holidays, and duplicate ICS UI keys. */
@RunWith(RobolectricTestRunner::class)
class CalendarProviderBugFixTest {

    @get:Rule
    val rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        FakeCalendarData.reset()
        FakeCalendarData.register()
    }

    @Test
    fun `toContentValues writes null EXDATE when exclusions are cleared`() {
        val values = D.event(exdate = emptyList()).toContentValues(1L)
        assertTrue(values.containsKey(CalendarContract.Events.EXDATE))
        assertNull(values.getAsString(CalendarContract.Events.EXDATE))
    }

    @Test
    fun `Event getAllEvents parses P3600S and P1W durations and prefixed EXDATE`() {
        val p3600s = D.event(id = 21, title = "CompactSec")
        val p1w = D.event(id = 22, title = "WeekDur")
        val prefixedExdate = D.event(id = 23, title = "PrefixedExdate")
        FakeCalendarData.events = listOf(
            FakeCalendarData.eventRow(p3600s, duration = "P3600S", endOverride = 0L),
            FakeCalendarData.eventRow(p1w, duration = "P1W", endOverride = 0L),
            FakeCalendarData.eventRow(prefixedExdate) +
                (CalendarContract.Events.EXDATE to "VALUE=DATE:20260312"),
        )
        val events = Event.getAllEvents(context)
        assertEquals(3, events.size)
        assertEquals(events[0].start + 3_600_000L, events[0].end)
        assertEquals(events[1].start + 7 * 86_400_000L, events[1].end)
        assertEquals(listOf(LocalDate(2026, 3, 12)), events[2].exdate)
    }

    @Test
    fun `Instance getInstances keeps rows with null TITLE instead of dropping them`() {
        FakeCalendarData.instances = listOf(
            FakeCalendarData.instanceRow(D.instance(id = 401, eventID = 10, title = "X")) +
                (CalendarContract.Instances.TITLE to null),
        )
        val start = Instant.fromEpochMilliseconds(D.at(D.TODAY, 0))
        val end = Instant.fromEpochMilliseconds(D.at(D.TODAY.plus(DatePeriod(days = 2)), 0))
        val instances = Instance.getInstances(context, start, end)
        assertEquals(1, instances.size)
        assertEquals("", instances[0].eventTitle)
    }

    @Test
    fun `HolidayCalendarManager does not collide legacy English calendar with non-English language`() {
        val deletedArgs = mutableListOf<String>()
        val insertedNames = mutableListOf<String>()
        val provider = object : ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?,
            ): Cursor {
                val cols = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.NAME)
                val cursor = MatrixCursor(cols)
                val args = selectionArgs?.toList().orEmpty()
                if ("holiday::CA" in args) {
                    cursor.addRow(arrayOf<Any?>(55L, "holiday::CA"))
                }
                return cursor
            }

            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri {
                values?.getAsString(CalendarContract.Calendars.NAME)?.let { insertedNames += it }
                return Uri.withAppendedPath(uri, "99")
            }

            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
                deletedArgs += selectionArgs?.toList().orEmpty()
                return 1
            }

            override fun update(
                uri: Uri,
                values: ContentValues?,
                selection: String?,
                selectionArgs: Array<out String>?,
            ): Int = 0
        }
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, provider)

        // Adding French Canada must NOT see legacy "holiday::CA" (English) as already present.
        HolidayCalendarManager.addCountry(context, "CA", "Canada", lang = "fr", languageName = "French")
        assertEquals(listOf("holiday::CA::fr"), insertedNames)

        // Removing French Canada must NOT delete legacy English "holiday::CA".
        HolidayCalendarManager.removeCountry(context, "CA", lang = "fr")
        assertTrue(deletedArgs.isEmpty(), "legacy English calendar should not be deleted: $deletedArgs")
    }

    @Test
    fun `ReminderScheduler reconcileAll preserves mirror when provider throws`() = runBlocking {
        val now = System.currentTimeMillis()
        val future = D.event(id = 888, reminders = listOf(10)).copy(
            start = now + 2 * 3_600_000L,
            end = now + 3 * 3_600_000L,
        )
        ReminderScheduler.reconcileAll(context, listOf(future))
        assertEquals(listOf(888L), ReminderMirror.read(context).map { it.eventId })

        val failingProvider = object : ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?,
            ): Cursor? = throw SecurityException("Provider locked")

            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(
                uri: Uri,
                values: ContentValues?,
                selection: String?,
                selectionArgs: Array<out String>?,
            ): Int = 0
        }
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, failingProvider)

        // Transient provider failure must NOT wipe the mirror.
        ReminderScheduler.reconcileAll(context)
        assertEquals(listOf(888L), ReminderMirror.read(context).map { it.eventId })
    }

    @Test
    fun `ImportIcsScreen renders duplicate events with identical start and title without crashing`() {
        FakeCalendarData.calendars = listOf(FakeCalendarData.calendarRow(D.PERSONAL))
        val file = File.createTempFile("dup-events", ".ics")
        file.writeText(
            listOf(
                "BEGIN:VCALENDAR", "VERSION:2.0",
                "BEGIN:VEVENT", "UID:dup-1", "SUMMARY:SameEvent",
                "DTSTART:20260501T090000Z", "DTEND:20260501T100000Z", "END:VEVENT",
                "BEGIN:VEVENT", "UID:dup-2", "SUMMARY:SameEvent",
                "DTSTART:20260501T090000Z", "DTEND:20260501T100000Z", "END:VEVENT",
                "END:VCALENDAR",
            ).joinToString("\r\n"),
        )
        val vm = CalendarViewModel(app)
        val stack = NavBackStack<Route>(arrayOf(Route.Calendar, Route.Settings.ImportIcs(listOf(Uri.fromFile(file).toString()))))
        rule.setContent { ImportIcsScreen(vm, stack, listOf(Uri.fromFile(file).toString())) }
        rule.waitUntil(8_000) {
            rule.onAllNodesWithText("SameEvent").fetchSemanticsNodes().isNotEmpty()
        }
        // Scroll the LazyColumn down so the second identical event composes alongside the first
        // without crashing on duplicate LazyColumn keys.
        rule.onNode(hasScrollAction()).performTouchInput { swipeUp() }
        rule.waitForIdle()
        assertEquals(2, vm.parsedIcsEvents.value?.size)
        assertEquals(2, rule.onAllNodesWithText("SameEvent").fetchSemanticsNodes().size)
        rule.onAllNodesWithText("SameEvent")[0].assertIsDisplayed()
        rule.onAllNodesWithText("SameEvent")[1].assertIsDisplayed()
    }
}
