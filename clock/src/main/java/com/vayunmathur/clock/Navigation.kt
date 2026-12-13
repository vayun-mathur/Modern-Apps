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
    val startTab =
        when (initialRoute) {
            is Route.Clock -> Route.Clock
            is Route.WorldClock -> Route.WorldClock
            is Route.Timer -> Route.Timer
            is Route.Stopwatch -> Route.Stopwatch
            else -> Route.Alarm
        }
    val pushedRoute =
        when (initialRoute) {
            is Route.Alarm, is Route.Clock, is Route.WorldClock, is Route.Timer, is Route.Stopwatch, null -> null
            else -> initialRoute
        }
    val isTabReady by clockViewModel.readinessForTab(startTab).collectAsStateWithLifecycle()
    // Clock (wall time only) and Stopwatch (DataStore-backed, no empty state)
    // do not wait on Room or World Clock sources; Alarm, Timer, and WorldClock
    // start on Route.Loading until their own initial source(s) have emitted.
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = isTabReady,
            target = { startTab },
            extra = listOfNotNull(pushedRoute),
        )
    // Subscribe only to the active startTab's required source(s) while
    // Route.Loading is on top so unrelated Room/DataStore reads and cities.bin
    // parsing never compete with cold-start launch.
    val isLoading = backStack.last() == Route.Loading
    LaunchedEffect(clockViewModel, startTab, isLoading) {
        if (!isLoading) return@LaunchedEffect
        when (startTab) {
            Route.Alarm -> launch { clockViewModel.alarms.collect {} }
            Route.Timer -> launch { clockViewModel.timers.collect {} }
            Route.WorldClock -> {
                clockViewModel.ensureCitiesLoaded()
                launch { clockViewModel.worldClockCities.collect {} }
            }
            else -> Unit
        }
    }
    ClockTabs(backStack, ds, clockViewModel, loadingTabRoute = startTab)
}
