package com.vayunmathur.clock.ui

/**
 * Watch navigation destinations. The root is the swipe pager
 * ([WearClockPage]s under [Home]); detail is a route carrying the alarm
 * id, never selection state, and pushes over the pager.
 */
sealed interface WearRoute {
    /** Root: the swipeable pager of top-level watch Clock pages. */
    data object Home : WearRoute

    /** One synced alarm's honest armed/display-only state, by phone alarm id. */
    data class AlarmDetail(
        val alarmId: Long,
    ) : WearRoute
}
