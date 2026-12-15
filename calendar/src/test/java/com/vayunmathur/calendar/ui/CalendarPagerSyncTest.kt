package com.vayunmathur.calendar.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import com.vayunmathur.calendar.platform.CalendarActions
import com.vayunmathur.calendar.platform.CalendarUiState
import com.vayunmathur.calendar.platform.CalendarViewModel
import kotlinx.datetime.LocalDate
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression tests for the day view flickering between the week's Sunday and today.
 *
 * The pager and the stored date are kept in sync by two effects. Week layouts store the
 * week's start (Sunday) as the viewed date, so switching into the day layout handed the
 * pager a stored Sunday while its carried-over page still meant today in the new layout;
 * the two effects then re-set each other's date forever and composition never idled.
 * Unlike the recording fakes in [CalendarComposeScreensTest], these actions feed the
 * reported date back into the screen, as the real ViewModel does.
 */
@RunWith(RobolectricTestRunner::class)
class CalendarPagerSyncTest {
    @get:Rule
    val rule = createComposeRule()

    private val tuesday = LocalDate(2026, 12, 15)
    private val sunday = LocalDate(2026, 12, 13)

    @Test
    fun `switching from week to day settles on the stored date`() {
        var dateViewing by mutableStateOf(tuesday)
        var layout by mutableStateOf(CalendarViewModel.CalendarLayout.FullWeek)
        val calls = mutableListOf<LocalDate>()
        val actions = object : CalendarActions {
            override fun setSelectedDate(date: LocalDate) {
                calls += date
                dateViewing = date
            }
            override fun setLayout(value: CalendarViewModel.CalendarLayout) { layout = value }
        }
        rule.setContent {
            CalendarScreen(CalendarUiState(layout = layout, dateViewing = dateViewing, today = tuesday), actions)
        }
        rule.waitForIdle()
        // The week pager normalizes the viewed date to the week's start.
        assertEquals(sunday, dateViewing)

        rule.runOnIdle { layout = CalendarViewModel.CalendarLayout.Day }
        // Never idle (an endless Sunday <-> Tuesday ping-pong) before the fix.
        rule.waitForIdle()
        assertEquals(sunday, dateViewing, "day view must open on the stored date, calls=$calls")
        assertTrue(calls.size <= 3, "pager/date sync must settle, calls=$calls")
    }

    @Test
    fun `day view opened on a restored week start settles there`() {
        var dateViewing by mutableStateOf(sunday)
        val calls = mutableListOf<LocalDate>()
        val actions = object : CalendarActions {
            override fun setSelectedDate(date: LocalDate) {
                calls += date
                dateViewing = date
            }
        }
        rule.setContent {
            CalendarScreen(
                CalendarUiState(
                    layout = CalendarViewModel.CalendarLayout.Day,
                    dateViewing = dateViewing, today = tuesday,
                ),
                actions,
            )
        }
        rule.waitForIdle()
        assertEquals(sunday, dateViewing, "day view must open on the restored date, calls=$calls")
        assertTrue(calls.size <= 3, "pager/date sync must settle, calls=$calls")
    }
}
