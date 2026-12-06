package com.vayunmathur.clock.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pager-state contract for the watch Clock root: the swipe trio (main
 * clock page, world clock, alarms), index round-trips, and the route
 * split (pages at the root, timers/stopwatch/alarm detail pushed over
 * the pager). The pager itself is Compose; this pins the pure state
 * it is built from.
 */
class WearClockPageTest {
    @Test
    fun pagesAreMainClockWorldThenAlarms() {
        assertEquals(
            listOf(
                WearClockPage.HOME,
                WearClockPage.WORLD,
                WearClockPage.ALARMS,
            ),
            WearClockPage.entries.toList(),
        )
        assertEquals(3, WearClockPage.entries.size)
    }

    @Test
    fun indexRoundTripsEveryPage() {
        WearClockPage.entries.forEach { page ->
            assertEquals(page, WearClockPage.fromIndex(WearClockPage.indexOf(page)))
        }
        assertEquals(0, WearClockPage.indexOf(WearClockPage.HOME))
        assertEquals(WearClockPage.entries.size - 1, WearClockPage.indexOf(WearClockPage.ALARMS))
    }

    @Test
    fun fromIndexNeverGoesOutOfBounds() {
        assertEquals(WearClockPage.HOME, WearClockPage.fromIndex(0))
        assertEquals(WearClockPage.ALARMS, WearClockPage.fromIndex(WearClockPage.entries.size - 1))
        // Wrap, never crash, on any index a pager could report mid-fling.
        assertEquals(WearClockPage.HOME, WearClockPage.fromIndex(WearClockPage.entries.size))
        assertEquals(WearClockPage.ALARMS, WearClockPage.fromIndex(-1))
    }

    @Test
    fun detailIsARouteNotAPage() {
        // Alarm detail pushes over the pager: it is a WearRoute, and no
        // pager page carries an alarm id.
        val detail: WearRoute = WearRoute.AlarmDetail(alarmId = 42L)
        assertTrue(detail is WearRoute.AlarmDetail)
        assertEquals(42L, (detail as WearRoute.AlarmDetail).alarmId)
        assertFalse(detail == WearRoute.Home)
    }

    @Test
    fun timersAndStopwatchAreRoutesNotPages() {
        // Timers/stopwatch keep full function as detail routes pushed
        // from the main clock page; they are not swipe pages.
        val timers: WearRoute = WearRoute.Timers
        val stopwatch: WearRoute = WearRoute.Stopwatch
        assertTrue(timers is WearRoute.Timers)
        assertTrue(stopwatch is WearRoute.Stopwatch)
        assertFalse(timers == WearRoute.Home)
        assertFalse(stopwatch == WearRoute.Home)
        assertFalse(timers == stopwatch)
        // The trio is exactly the swipe set: three pages, none of them
        // a timers/stopwatch page.
        assertEquals(
            listOf("HOME", "WORLD", "ALARMS"),
            WearClockPage.entries.map { it.name },
        )
    }
}
