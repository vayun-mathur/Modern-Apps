package com.vayunmathur.clock.ui

/**
 * The watch Clock's top-level swipe pages, in swipe order: the main
 * clock face, world clock, alarms.
 *
 * This is the root-level page set of the watch experience. Timers and
 * stopwatch are not pages — they keep their full function as
 * [WearRoute.Timers] / [WearRoute.Stopwatch] detail routes pushed over
 * the pager from the main clock page, like [WearRoute.AlarmDetail].
 * Pure (no Compose/Android) so the ordering contract is unit-testable.
 */
enum class WearClockPage {
    HOME,
    WORLD,
    ALARMS,
    ;

    /** Index helpers mapping between pager positions and [WearClockPage] entries. */
    companion object {
        /** Page at pager [index]; indices wrap the enum order, never out of bounds. */
        fun fromIndex(index: Int): WearClockPage = entries[Math.floorMod(index, entries.size)]

        /** Pager index of [page]. */
        fun indexOf(page: WearClockPage): Int = page.ordinal
    }
}
