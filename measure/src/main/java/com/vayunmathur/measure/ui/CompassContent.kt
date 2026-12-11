package com.vayunmathur.measure.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.CompassCalibrationBanner
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.measure.R
import com.vayunmathur.measure.domain.Units
import com.vayunmathur.measure.platform.CompassActions
import com.vayunmathur.measure.platform.CompassUiState
import com.vayunmathur.measure.ui.components.CompassDial

private val COMPASS_WIDE_MAX_WIDTH = 960.dp
private val MIN_TOUCH_TARGET = 48.dp

@Composable
fun CompassContent(
    state: CompassUiState,
    actions: CompassActions,
    onOpenSettings: () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
) {
    val heading =
        if (state.useTrueNorth && state.hasLocation) {
            state.azimuthTrueDeg
        } else {
            state.azimuthMagDeg
        }
    val cardinals = stringArrayResource(R.array.compass_cardinals)
    val headingLabel = "${Units.formatBearing(heading)} ${cardinals[Units.cardinalIndex(heading)]}"
    val dialDescription =
        state.heldBearingDeg?.let { held ->
            stringResource(
                R.string.compass_dial_held_description,
                headingLabel,
                Units.formatBearing(held),
            )
        } ?: stringResource(R.string.compass_dial_description, headingLabel)
    val useTwoPane = isExpandedWidth() || (isMediumWidth() && isCompactHeight())

    AppScaffold(
        title = stringResource(R.string.tool_compass),
        actions = { IconButton(onClick = onOpenSettings) { IconSettings() } },
        bottomBar = bottomBar,
    ) { padding ->
        if (useTwoPane) {
            DesktopMaxWidthContainer(
                modifier = Modifier.padding(padding),
                maxWidth = COMPASS_WIDE_MAX_WIDTH,
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CompassDial(
                            headingDeg = heading,
                            heldBearingDeg = state.heldBearingDeg,
                            cardinals = cardinals,
                            description = dialDescription,
                            modifier =
                                Modifier
                                    .fillMaxHeight()
                                    .aspectRatio(1f, matchHeightConstraintsFirst = true)
                                    .padding(8.dp),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CompassHeadingReadout(headingLabel, state)
                        CompassStatusAndControls(state, actions)
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CompassHeadingReadout(headingLabel, state)
                CompassDial(
                    headingDeg = heading,
                    heldBearingDeg = state.heldBearingDeg,
                    cardinals = cardinals,
                    description = dialDescription,
                    modifier =
                        Modifier
                            .weight(1f)
                            .aspectRatio(1f, matchHeightConstraintsFirst = true)
                            .padding(8.dp),
                )
                CompassStatusAndControls(state, actions)
            }
        }
    }
}

@Composable
private fun CompassHeadingReadout(
    headingLabel: String,
    state: CompassUiState,
) {
    Text(
        headingLabel,
        style = MaterialTheme.typography.displaySmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            Modifier.semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
    )
    Text(
        // Without a location fix declination is unknown, so "true north" would
        // be a claim the app cannot back up.
        stringResource(
            if (state.useTrueNorth && state.hasLocation) {
                R.string.compass_true_north
            } else {
                R.string.compass_magnetic_north
            },
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompassStatusAndControls(
    state: CompassUiState,
    actions: CompassActions,
) {
    CompassCalibrationBanner(state.accuracy)
    if (state.tiltWarning) {
        Text(
            stringResource(R.string.compass_tilt_warning),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    if (state.hasLocation) {
        Text(
            stringResource(
                R.string.compass_declination,
                Units.formatAngle(state.declinationDeg),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    } else {
        Text(
            stringResource(R.string.compass_no_location),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }

    Spacer(Modifier.height(4.dp))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            onClick = { actions.setUseTrueNorth(!state.useTrueNorth) },
            enabled = state.hasLocation,
            modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
        ) {
            Text(
                stringResource(
                    if (state.useTrueNorth) {
                        R.string.compass_show_magnetic
                    } else {
                        R.string.compass_show_true_north
                    },
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        OutlinedButton(
            onClick = {
                if (state.heldBearingDeg == null) {
                    actions.holdBearing()
                } else {
                    actions.clearHeldBearing()
                }
            },
            modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
        ) {
            Text(
                stringResource(
                    if (state.heldBearingDeg == null) {
                        R.string.compass_hold_bearing
                    } else {
                        R.string.compass_release_bearing
                    },
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
