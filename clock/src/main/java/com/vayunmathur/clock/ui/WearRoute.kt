package com.vayunmathur.clock.ui

/**
 * Watch navigation destinations. The root is the swipe pager
 * ([WearClockPage]s under [Home]); detail screens are routes, never
 * selection state, and push over the pager: one alarm by id, plus the
 * watch-native timers and stopwatch reached from the main clock page.
 * Back (system back, or a detail's explicit home navigation) pops back
 * to the pager page the user left.
 */
sealed interface WearRoute {
    /** Root: the swipeable pager of top-level watch Clock pages. */
    data object Home : WearRoute

    /** One synced alarm's honest armed/display-only state, by phone alarm id. */
    data class AlarmDetail(
        val alarmId: Long,
    ) : WearRoute

    /** Watch-native timers, pushed over the pager from the main clock page. */
    data object Timers : WearRoute

    /** Watch-native stopwatch, pushed over the pager from the main clock page. */
    data object Stopwatch : WearRoute
}
