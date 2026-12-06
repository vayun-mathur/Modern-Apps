package com.vayunmathur.clock.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pager-state contract for the watch Clock root: page order, index
 * round-trips, and the route split (pages at the root, detail pushed).
 * The pager itself is Compose; this pins the pure state it is built from.
 */
class WearClockPageTest {
    @Test
    fun pagesAreHomeThenSectionsInMenuOrder() {
        assertEquals(
            listOf(
                WearClockPage.HOME,
                WearClockPage.WORLD,
                WearClockPage.ALARMS,
                WearClockPage.TIMERS,
                WearClockPage.STOPWATCH,
            ),
            WearClockPage.entries.toList(),
        )
    }

    @Test
    fun indexRoundTripsEveryPage() {
        WearClockPage.entries.forEach { page ->
            assertEquals(page, WearClockPage.fromIndex(WearClockPage.indexOf(page)))
        }
        assertEquals(0, WearClockPage.indexOf(WearClockPage.HOME))
        assertEquals(WearClockPage.entries.size - 1, WearClockPage.indexOf(WearClockPage.STOPWATCH))
    }

    @Test
    fun fromIndexNeverGoesOutOfBounds() {
        assertEquals(WearClockPage.HOME, WearClockPage.fromIndex(0))
        assertEquals(WearClockPage.STOPWATCH, WearClockPage.fromIndex(WearClockPage.entries.size - 1))
        // Wrap, never crash, on any index a pager could report mid-fling.
        assertEquals(WearClockPage.HOME, WearClockPage.fromIndex(WearClockPage.entries.size))
        assertEquals(WearClockPage.STOPWATCH, WearClockPage.fromIndex(-1))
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
}
