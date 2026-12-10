package com.vayunmathur.clock

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.clock.platform.ClockViewModel
import com.vayunmathur.clock.ui.ClockTabs
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import kotlinx.coroutines.launch

@Composable
fun Navigation(
    ds: DataStoreUtils,
    clockViewModel: ClockViewModel,
    initialRoute: Route?,
) {
    // A tab deep link (Alarm/Clock/WorldClock/Timer/Stopwatch) is the start
    // destination itself; any other initial route (dialog/settings) is
    // pushed over the default Alarm tab so back returns to a tab.
    val startTab = when (initialRoute) {
        is Route.Clock -> Route.Clock
        is Route.WorldClock -> Route.WorldClock
        is Route.Timer -> Route.Timer
        is Route.Stopwatch -> Route.Stopwatch
        else -> Route.Alarm
    }
    val pushedRoute = when (initialRoute) {
        is Route.Alarm, is Route.Clock, is Route.WorldClock, is Route.Timer, is Route.Stopwatch, null -> null
        else -> initialRoute
    }
    val hasLoaded by clockViewModel.hasLoaded.collectAsStateWithLifecycle()
    // Clock (wall time only) and Stopwatch (DataStore-backed, no empty state)
    // do not read Room alarms/timers; Alarm, WorldClock, and Timer start on
    // Route.Loading until initial DAO/DataStore snapshots have emitted.
    val needsInitialLoad = startTab == Route.Alarm || startTab == Route.WorldClock || startTab == Route.Timer
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded || !needsInitialLoad,
        target = { startTab },
        extra = listOfNotNull(pushedRoute),
    )
    // Keep alarms, timers, and world-clock flows subscribed while Route.Loading
    // is the active destination so initial snapshots emit and flip hasLoaded.
    val isLoading = backStack.last() == Route.Loading
    LaunchedEffect(clockViewModel, isLoading) {
        if (!isLoading) return@LaunchedEffect
        launch { clockViewModel.alarms.collect {} }
        launch { clockViewModel.timers.collect {} }
        launch { clockViewModel.worldClockCities.collect {} }
    }
    ClockTabs(backStack, ds, clockViewModel, loadingTabRoute = startTab)
}
