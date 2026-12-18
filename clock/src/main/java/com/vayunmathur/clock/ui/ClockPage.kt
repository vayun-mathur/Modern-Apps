package com.vayunmathur.clock.ui

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.clock.R
import com.vayunmathur.clock.Route
import com.vayunmathur.clock.platform.ClockUiState
import com.vayunmathur.clock.platform.ClockViewModel
import com.vayunmathur.clock.platform.WorldClock
import com.vayunmathur.clock.platform.WorldClockCities
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.rememberClock
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

private const val TAG = "ClockPage"

/** Binds [ClockViewModel] to the stateless [ClockScreen]. */
@Composable
fun ClockPage(
    backStack: NavBackStack<Route>,
    ds: DataStoreUtils,
    clockViewModel: ClockViewModel,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // The clock tab shows seconds in the header and minutes in the world-clock rows, so
    // it ticks once a second — not on the ViewModel's 100ms stopwatch flow. A getter rather
    // than a value so the tick reaches only the labels that display it.
    val clock = rememberClock()
    val now = remember(clock) { { Instant.fromEpochMilliseconds(clock()) } }
    LaunchedEffect(clockViewModel) { clockViewModel.ensureCitiesLoaded() }
    val cities by clockViewModel.cities.collectAsState()
    val selectedCities by clockViewModel.worldClockCities.collectAsState()
    val hasLoadedWorldClock by clockViewModel.hasLoadedWorldClock.collectAsState()

    ClockScreen(
        backStack = backStack,
        state =
            ClockUiState(
                now = now,
                zone = TimeZone.currentSystemDefault(),
                is24Hour = DateFormat.is24HourFormat(context),
                worldClocks =
                    selectedCities.mapNotNull { city ->
                        cities?.get(city)?.let { tzId ->
                            runCatching { WorldClock(city, TimeZone.of(tzId)) }.getOrNull()
                        }
                    },
            ),
        isLoading = !hasLoadedWorldClock,
        onReorder = { reordered ->
            scope.launch {
                @Suppress("TooGenericExceptionCaught")
                try {
                    WorldClockCities.set(ds, reordered)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.error(TAG, "Failed to persist world clock order", e)
                    AppMessages.show(context.getString(R.string.error_save_failed))
                }
            }
        },
    )
}
