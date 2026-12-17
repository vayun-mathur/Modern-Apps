package com.vayunmathur.calendar.data

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.calendar.CalendarTestData as D
import com.vayunmathur.calendar.FakeCalendarData
import com.vayunmathur.calendar.platform.CalendarViewModel
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Regression tests for the fresh-install bug: no default calendar, lost events. */
@RunWith(RobolectricTestRunner::class)
class DefaultCalendarTest {
    private val context: Application = ApplicationProvider.getApplicationContext()

    @BeforeTest
    fun setUp() {
        FakeCalendarData.reset()
        FakeCalendarData.register()
    }

    @AfterTest
    fun tearDown() {
        FakeCalendarData.reset()
    }

    @Test
    fun `needsDefaultCalendar only when nothing is writable`() {
        assertTrue(Calendar.needsDefaultCalendar(emptyList()))
        assertTrue(Calendar.needsDefaultCalendar(listOf(D.READONLY)))
        assertFalse(Calendar.needsDefaultCalendar(listOf(D.PERSONAL)))
        assertFalse(Calendar.needsDefaultCalendar(listOf(D.READONLY, D.PERSONAL)))
    }

    @Test
    fun `ensure creates one writable visible calendar when provider is empty`() {
        val created = Calendar.ensureWritableCalendars(context, "My Calendar")
        assertEquals(1, created?.size)
        val calendar = created!!.single()
        assertEquals("My Calendar", calendar.displayName)
        assertEquals(Calendar.LOCAL_ACCOUNT_NAME, calendar.accountName)
        assertTrue(calendar.canModify)
        assertTrue(calendar.visible)
        // A second call reuses it instead of creating a duplicate.
        assertEquals(created, Calendar.ensureWritableCalendars(context, "My Calendar"))
        assertEquals(1, FakeCalendarData.calendars.size)
    }

    @Test
    fun `ensure creates a writable calendar when only read-only calendars exist`() {
        FakeCalendarData.calendars = listOf(FakeCalendarData.calendarRow(D.READONLY))
        val calendars = Calendar.ensureWritableCalendars(context, "My Calendar")
        assertEquals(2, calendars?.size)
        assertTrue(calendars!!.any { it.canModify && it.visible })
    }

    @Test
    fun `ensure leaves an existing writable calendar untouched`() {
        FakeCalendarData.calendars = listOf(FakeCalendarData.calendarRow(D.PERSONAL))
        val calendars = Calendar.ensureWritableCalendars(context, "My Calendar")
        assertEquals(listOf(D.PERSONAL.id), calendars?.map { it.id })
        assertEquals(1, FakeCalendarData.calendars.size)
    }

    @Test
    fun `view model loads the default calendar on a fresh install`() {
        val viewModel = CalendarViewModel(context)
        var waited = 0
        while (!viewModel.hasLoaded.value && waited < 200) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
            waited++
        }
        assertTrue(viewModel.hasLoaded.value)
        assertEquals(1, viewModel.calendars.value.size)
        assertTrue(viewModel.calendars.value.single().canModify)
    }
}
