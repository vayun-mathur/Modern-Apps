package com.vayunmathur.astronomy.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.astronomy.R
import com.vayunmathur.astronomy.Route
import com.vayunmathur.astronomy.domain.engine.RiseSetCalculator
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBarOverlay
import com.vayunmathur.library.util.NavBackStack
import kotlinx.datetime.TimeZone
import kotlin.time.ExperimentalTime
import com.vayunmathur.library.ui.R as UiR

/**
 * The object-detail screen, with no dependency on the ViewModel so it can be rendered
 * from a `@Preview` — see `src/screenshotTest`, which is where the store listing images
 * come from. [timeZone] is explicit so a preview can pin the rise/transit/set labels to
 * a fixed zone instead of the host's.
 */
@OptIn(ExperimentalTime::class)
@Composable
fun ObjectDetailScreen(
    backStack: NavBackStack<Route>,
    detail: DetailInfo?,
    objectId: String,
    riseSet: RiseSetCalculator.RiseTransitSet?,
    hasTrajectory: Boolean,
    timeZone: TimeZone,
) {
    // Dialog detail: already correct metadata, just letterbox the column on
    // expanded windows so it keeps a readable measure on desktop.
    DesktopMaxWidthContainer {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (detail == null) {
                Text(stringResource(R.string.object_not_found, objectId))
                return@Column
            }
            Text(detail.title, style = MaterialTheme.typography.headlineSmall)
            Text(detail.subtitle, style = MaterialTheme.typography.bodyMedium)

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.ra_dec, detail.raDeg.format(2), detail.decDeg.format(2)))
                    Text(stringResource(R.string.ra_h_h, (detail.raDeg / 15.0).format(2)))
                    detail.altAz?.let { Text(stringResource(R.string.alt_az, it.first.format(1), it.second.format(1))) }
                    detail.mag?.let { Text(stringResource(R.string.mag, it.format(1))) }
                    detail.extra?.let { Text(it) }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.rise_transit_set), style = MaterialTheme.typography.titleSmall)
                    val rs = riseSet
                    if (rs == null) {
                        Text(stringResource(R.string.calculating))
                    } else if (rs.isNeverUp) {
                        Text(stringResource(R.string.never_rises_at_this_location))
                    } else if (rs.isCircumpolar) {
                        Text(stringResource(R.string.circumpolar_never_sets))
                    } else {
                        Text(
                            stringResource(
                                R.string.rise_1,
                                rs.riseJd?.let { formatJdInZone(it, timeZone) } ?: "—",
                            ),
                        )
                        Text(
                            stringResource(
                                R.string.transit_1,
                                rs.transitJd?.let { formatJdInZone(it, timeZone) } ?: "—",
                            ),
                        )
                        Text(
                            stringResource(
                                R.string.set_1,
                                rs.setJd?.let { formatJdInZone(it, timeZone) } ?: "—",
                            ),
                        )
                    }
                }
            }

            // No center button per request – detail only, view always follows phone
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { backStack.pop() }) { Text(stringResource(UiR.string.close)) }
            }

            if (hasTrajectory) {
                Text(
                    stringResource(R.string.trajectory_24h_15m_steps_yellow_line_on),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }

        TopAppBarOverlay(
            modifier = Modifier.align(Alignment.TopCenter),
            onNavigateBack = { backStack.pop() },
        )
    }
}

private fun Double.format(d: Int): String = "%.${d}f".format(this)
