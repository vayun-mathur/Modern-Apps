package com.vayunmathur.calendar.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.vayunmathur.calendar.data.Instance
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
import kotlin.time.Instant
import com.vayunmathur.calendar.CalendarTestData as D

@RunWith(RobolectricTestRunner::class)
class CalendarYearViewTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `year screen shows year title queries buffered year window and tapping month opens month view`() {
        val queriedRanges = mutableListOf<Pair<Instant, Instant>>()
        val actions =
            object : CalendarActions {
                var chosenLayout: CalendarViewModel.CalendarLayout? = null
                var selected: LocalDate? = null
                var datePicker: LocalDate? = null

                override fun setLayout(layout: CalendarViewModel.CalendarLayout) {
                    chosenLayout = layout
                }

                override fun setSelectedDate(date: LocalDate) {
                    selected = date
                }

                override fun openDatePicker(date: LocalDate) {
                    datePicker = date
                }

                override suspend fun visibleInstances(
                    start: Instant,
                    end: Instant,
                ): List<Instance> {
                    queriedRanges += start to end
                    return emptyList()
                }
            }
        rule.setContent {
            CalendarScreen(
                state =
                    CalendarUiState(
                        layout = CalendarViewModel.CalendarLayout.Year,
                        dateViewing = D.TODAY,
                        today = D.TODAY,
                        events = listOf(D.event()),
                        calendars = mapOf(D.PERSONAL.id to D.PERSONAL, D.WORK.id to D.WORK),
                        calendarVisibility = mapOf(D.PERSONAL.id to true, D.WORK.id to true),
                    ),
                actions = actions,
            )
        }
        rule.waitForIdle()

        // Top-bar title displays the bare year ("2026") rather than "Mar 2026", and opens GotoDate.
        rule.onNodeWithText("Mar 2026").assertDoesNotExist()
        rule.onNodeWithText("2026").assertIsDisplayed().performClick()
        assertEquals(D.TODAY, actions.datePicker)

        // Windowed query for 2026 covers Dec 1 2025 through Jan 31 2027 (+/- 1 month buffer).
        val (expectedStart, expectedEnd) = yearInstanceQueryRange(2026)
        assertTrue(
            queriedRanges.any { (start, end) -> start == expectedStart && end == expectedEnd },
            "Expected buffered 2026 query window ($expectedStart..$expectedEnd), got $queriedRanges",
        )

        // Tapping current month (March) jumps to Month view preserving today.
        rule.onNodeWithContentDescription("March 2026").performScrollTo().performClick()
        assertEquals(D.TODAY, actions.selected)
        assertEquals(CalendarViewModel.CalendarLayout.Month, actions.chosenLayout)

        // Tapping another month (July) jumps to Month view on the 1st of that month.
        rule.onNodeWithContentDescription("July 2026").performScrollTo().performClick()
        assertEquals(LocalDate(2026, 7, 1), actions.selected)
        assertEquals(CalendarViewModel.CalendarLayout.Month, actions.chosenLayout)
    }

    @Test
    fun `layout dropdown lists Year and selecting it sets Year layout`() {
        var chosenLayout: CalendarViewModel.CalendarLayout? = null
        val actions =
            object : CalendarActions {
                override fun setLayout(layout: CalendarViewModel.CalendarLayout) {
                    chosenLayout = layout
                }
            }
        rule.setContent {
            CalendarScreen(
                state =
                    CalendarUiState(
                        layout = CalendarViewModel.CalendarLayout.Month,
                        dateViewing = D.TODAY,
                        today = D.TODAY,
                        previewInstances = emptyList(),
                    ),
                actions = actions,
            )
        }
        rule.onNodeWithText("M").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Year").performClick()
        assertEquals(CalendarViewModel.CalendarLayout.Year, chosenLayout)
    }
}
