package com.vayunmathur.calendar.util

// FIXTURE RELATIVE-TIME EXCEPTION: the events are seeded relative to the wall clock the
// scheduler reads internally, so their reminders are in the future and actually arm; a fixed
// past instant would silently change the branch under test.

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.os.Looper
import android.provider.CalendarContract
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.calendar.CalendarTestData as D
import com.vayunmathur.calendar.FakeCalendarData
import com.vayunmathur.calendar.data.ReminderMirror
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.calendar.platform.ReminderScheduler
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class DeleteCalendarReminderTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun reminderRow(eventId: Long, minutes: Int): Map<String, Any?> = mapOf(
        CalendarContract.Reminders.EVENT_ID to eventId,
        CalendarContract.Reminders.MINUTES to minutes,
    )

    @Before
    fun setUp() {
        FakeCalendarData.reset()
        FakeCalendarData.register()
        val now = System.currentTimeMillis()
        val doomed = D.event(
            id = 42, calendar = D.PERSONAL, title = "Doomed standup", reminders = listOf(10),
        ).copy(start = now + 2 * 3_600_000L, end = now + 2 * 3_600_000L + 1_800_000L)
        val keeper = D.event(
            id = 43, calendar = D.WORK, title = "Keeper review", reminders = listOf(10),
        ).copy(start = now + 3 * 3_600_000L, end = now + 3 * 3_600_000L + 1_800_000L)
        FakeCalendarData.calendars = listOf(
            FakeCalendarData.calendarRow(D.PERSONAL),
            FakeCalendarData.calendarRow(D.WORK),
        )
        FakeCalendarData.events = listOf(
            FakeCalendarData.eventRow(doomed),
            FakeCalendarData.eventRow(keeper),
        )
        FakeCalendarData.reminders = listOf(reminderRow(42, 10), reminderRow(43, 10))
        FakeCalendarData.instances = emptyList()
    }

    private fun loadedVm(): CalendarViewModel {
        val vm = CalendarViewModel(app)
        var waited = 0
        while (vm.events.value.size != 2 && waited < 200) {
            shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10); waited++
        }
        assertEquals(2, vm.events.value.size)
        return vm
    }

    @Test
    fun `deleting a calendar cancels its events reminder alarms and mirror entries`() = runBlocking {
        val vm = loadedVm()
        // Arm both events' reminders, as a boot/unlock reconcile would.
        ReminderScheduler.reconcileAll(context, vm.events.value)
        assertEquals(
            setOf(42L, 43L),
            ReminderMirror.read(context).map { it.eventId }.toSet(),
        )
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        assertEquals(2, shadowOf(alarmManager).scheduledAlarms.size)

        // The provider cascades a calendar delete to its events and reminders.
        FakeCalendarData.calendars = listOf(FakeCalendarData.calendarRow(D.WORK))
        FakeCalendarData.events = FakeCalendarData.events.filter {
            it[CalendarContract.Events.CALENDAR_ID] != 1L
        }
        FakeCalendarData.reminders = listOf(reminderRow(43, 10))

        vm.deleteCalendar(1)
        var waited = 0
        while (
            (vm.events.value.any { it.calendarID == 1L } ||
                vm.calendars.value.any { it.id == 1L }) && waited < 200
        ) {
            shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10); waited++
        }

        // The deleted calendar's event is gone from the cache, its alarm is
        // cancelled, and only the surviving calendar's reminder stays armed
        // (in AlarmManager and in the locked-boot mirror).
        assertTrue(vm.events.value.none { it.calendarID == 1L }, "events: ${vm.events.value}")
        assertEquals(listOf(43L), vm.events.value.map { it.id })
        assertEquals(1, shadowOf(alarmManager).scheduledAlarms.size)
        assertEquals(listOf(43L), ReminderMirror.read(context).map { it.eventId })
    }
}
