package com.vayunmathur.clock.ui

import androidx.compose.runtime.Composable

/**
 * Standalone watch Stopwatch launcher entry: watch-native stopwatch with laps.
 * Completely disconnected from Clock, Alarm, and Timer; back exits Stopwatch
 * cleanly while persisted state stays in [com.vayunmathur.clock.data.WearClockStore].
 */
class WearStopwatchActivity : WearClockShellActivity<Unit>(Unit) {
    @Composable
    override fun Screen(
        route: Unit,
        navigate: (Unit) -> Unit,
    ) {
        WearStopwatchScreen(store = store)
    }
}
