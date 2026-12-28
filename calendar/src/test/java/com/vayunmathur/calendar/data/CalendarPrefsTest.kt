package com.vayunmathur.calendar.data

import android.app.Application
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.calendar.platform.CalendarViewModel
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class CalendarPrefsTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `scheduled reminder codes round-trip and recover from corrupted preference type`() {
        CalendarPrefs.saveScheduledReminderCodes(app, setOf(101, 202, 303))
        assertEquals(setOf(101, 202, 303), CalendarPrefs.loadScheduledReminderCodes(app))

        // Simulate corrupted SharedPreferences entry (String instead of Set<String>).
        app
            .getSharedPreferences("calendar_reminders", Context.MODE_PRIVATE)
            .edit()
            .putString("scheduled_request_codes", "corrupt")
            .commit()
        assertEquals(emptySet(), CalendarPrefs.loadScheduledReminderCodes(app))
    }

    @Test
    fun `CalendarViewModel restores selectedDate from SavedStateHandle across process death`() {
        val savedDate = LocalDate(2026, 9, 21)
        val handle = SavedStateHandle()
        val first = CalendarViewModel(app, handle)
        first.setSelectedDate(savedDate)

        val restored = CalendarViewModel(app, handle)
        assertEquals(savedDate, restored.selectedDate.value)
    }

    @Test
    fun `CalendarPrefs persists Year layout and falls back cleanly on corrupt layout name`() =
        runBlocking {
            CalendarPrefs.setLayoutName(app, CalendarViewModel.CalendarLayout.Year.name)
            assertEquals(CalendarViewModel.CalendarLayout.Year.name, CalendarPrefs.getLayoutName(app))
            val restoredYear = CalendarViewModel(app)
            assertEquals(CalendarViewModel.CalendarLayout.Year, restoredYear.currentLayout.value)

            CalendarPrefs.setLayoutName(app, "NON_EXISTENT_LAYOUT")
            val fallback = CalendarViewModel(app)
            assertEquals(CalendarViewModel.CalendarLayout.FullWeek, fallback.currentLayout.value)

            CalendarPrefs.setLayoutName(app, CalendarViewModel.CalendarLayout.FullWeek.name)
        }
}
