package com.vayunmathur.clock.ui

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.clock.platform.ClockUiState
import com.vayunmathur.library.ui.rememberClock
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

/** Binds the local time source to the stateless main clock face ([ClockScreen]). */
@Composable
fun ClockPage() {
    val context = LocalContext.current
    // The clock face shows seconds, so it ticks once a second — not on the
    // ViewModel's 100ms stopwatch flow. A getter rather than a value so the
    // tick reaches only the labels that display it.
    val clock = rememberClock()
    val now = remember(clock) { { Instant.fromEpochMilliseconds(clock()) } }

    ClockScreen(
        state =
            ClockUiState(
                now = now,
                zone = TimeZone.currentSystemDefault(),
                is24Hour = DateFormat.is24HourFormat(context),
            ),
    )
}
