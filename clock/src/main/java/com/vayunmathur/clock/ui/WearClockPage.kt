package com.vayunmathur.clock.ui

/**
 * The watch Clock's top-level swipe pages, in swipe order.
 *
 * This is the root-level page set of the watch experience: [HOME] is the
 * time face with jump chips, the other four are the clock sections that
 * used to be separate back-stack destinations. Alarm detail is not a
 * page — it pushes over the pager as a [WearRoute.AlarmDetail] route.
 * Pure (no Compose/Android) so the ordering contract is unit-testable.
 */
enum class WearClockPage {
    HOME,
    WORLD,
    ALARMS,
    TIMERS,
    STOPWATCH,
    ;

    companion object {
        /** Page at pager [index]; indices wrap the enum order, never out of bounds. */
        fun fromIndex(index: Int): WearClockPage = entries[Math.floorMod(index, entries.size)]

        /** Pager index of [page]. */
        fun indexOf(page: WearClockPage): Int = page.ordinal
    }
}
