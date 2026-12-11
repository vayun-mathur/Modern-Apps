package com.vayunmathur.clock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vayunmathur.clock.R
import com.vayunmathur.clock.platform.ClockUiState
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import kotlinx.datetime.toLocalDateTime

/**
 * The main clock face, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 * World clocks live on their own sibling page ([WorldClockScreen]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClockScreen(state: ClockUiState) {
    LazyListScaffold(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            val is24h = state.is24Hour
            val time = state.now().toLocalDateTime(state.zone)
            Box(Modifier.fillParentMaxWidth(), contentAlignment = Alignment.Center) {
                Row(
                    modifier =
                        Modifier
                            .widthIn(max = DesktopContentMaxWidth)
                            .fillMaxWidth()
                            .semantics(mergeDescendants = true) {},
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        DateString.timeSecondsNumeric(time.time, is24h),
                        style = MaterialTheme.typography.displayLarge,
                    )
                    if (!is24h) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (time.time.hour >= 12) {
                                stringResource(R.string.time_pm)
                            } else {
                                stringResource(R.string.time_am)
                            },
                            style = MaterialTheme.typography.displayMedium,
                        )
                    }
                }
            }
        }
        item {
            val time = state.now().toLocalDateTime(state.zone)
            Text(
                DateString.dateWeekdayNoYear(time.date),
                Modifier.fillParentMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }
    }
}
