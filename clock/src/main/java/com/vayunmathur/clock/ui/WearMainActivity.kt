package com.vayunmathur.clock.ui

import androidx.compose.runtime.Composable

/**
 * Standalone watch Clock launcher entry: shows the local clock and synced
 * world clocks. Completely disconnected from Alarm, Timer, and Stopwatch;
 * back or swipe-to-dismiss exits Clock cleanly.
 */
class WearMainActivity : WearClockShellActivity<Unit>(Unit) {
    @Composable
    override fun Screen(
        route: Unit,
        navigate: (Unit) -> Unit,
    ) {
        WearHomeScreen(store = store)
    }
}
