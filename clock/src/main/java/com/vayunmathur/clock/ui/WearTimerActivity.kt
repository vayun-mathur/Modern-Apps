package com.vayunmathur.clock.ui

import androidx.compose.runtime.Composable

/**
 * Standalone watch Timer launcher entry: watch-native countdown timers.
 * Completely disconnected from Clock, Alarm, and Stopwatch; back exits
 * Timer cleanly while running timers continue from [com.vayunmathur.clock.data.WearClockStore].
 */
class WearTimerActivity : WearClockShellActivity<Unit>(Unit) {
    @Composable
    override fun Screen(
        route: Unit,
        navigate: (Unit) -> Unit,
    ) {
        WearTimersScreen(store = store)
    }
}
