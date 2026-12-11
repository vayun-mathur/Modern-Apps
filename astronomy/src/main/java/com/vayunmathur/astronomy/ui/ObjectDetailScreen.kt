package com.vayunmathur.astronomy.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.astronomy.R
import com.vayunmathur.astronomy.Route
import com.vayunmathur.astronomy.domain.engine.RiseSetCalculator
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.SwappedContent
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import kotlinx.datetime.TimeZone
import kotlin.time.ExperimentalTime
import com.vayunmathur.library.ui.R as UiR

/**
 * The object-detail dialog body, with no dependency on the ViewModel so it can be rendered
 * from a `@Preview` — see `src/screenshotTest`, which is where the store listing images
 * come from. [timeZone] is explicit so a preview can pin the rise/transit/set labels to
 * a fixed zone instead of the host's.
 *
 * Hosted as a `DialogPage()` route (see Navigation.kt): the dialog window centres
 * this content and handles outside-tap / system-back dismissal, so the body is a
 * centred, wrap-height card on a solid surface — never a full-screen column, no
 * status-bar padding, and no back button of its own.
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
    Box(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier =
                Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            ObjectDetailContent(
                detail = detail,
                objectId = objectId,
                riseSet = riseSet,
                hasTrajectory = hasTrajectory,
                timeZone = timeZone,
                onClose = { backStack.pop() },
            )
        }
    }
}

/**
 * Shared scrollable body for [ObjectDetailScreen] and the expanded-width side info panel on
 * [SkyMapScreen], with heading and live-region semantics for TalkBack.
 */
@OptIn(ExperimentalTime::class)
@Composable
internal fun ObjectDetailContent(
    detail: DetailInfo?,
    objectId: String,
    riseSet: RiseSetCalculator.RiseTransitSet?,
    hasTrajectory: Boolean,
    timeZone: TimeZone,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (detail == null) {
            Text(
                stringResource(R.string.object_not_found, objectId),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Text(
                detail.title,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail.subtitle.isNotBlank()) {
                Text(
                    detail.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.ra_dec, detail.raDeg.format(2), detail.decDeg.format(2)))
                    Text(stringResource(R.string.ra_h_h, (detail.raDeg / 15.0).format(2)))
                    detail.altAz?.let {
                        Text(
                            stringResource(R.string.alt_az, it.first.format(1), it.second.format(1)),
                        )
                    }
                    detail.mag?.let { Text(stringResource(R.string.mag, it.format(1))) }
                    detail.extra?.let { Text(it) }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.rise_transit_set),
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    SwappedContent(
                        state = riseSet,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    ) { rs ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                }
            }

            if (hasTrajectory) {
                Text(
                    stringResource(R.string.trajectory_24h_15m_steps_yellow_line_on),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // No center button per request – detail only, view always follows phone
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            OutlinedButton(onClick = onClose) { Text(stringResource(UiR.string.close)) }
        }
    }
}

private fun Double.format(d: Int): String = "%.${d}f".format(this)
