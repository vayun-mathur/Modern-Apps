package com.vayunmathur.measure.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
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
import com.vayunmathur.measure.domain.HeldOrientation
import com.vayunmathur.measure.domain.Units
import com.vayunmathur.measure.platform.LevelActions
import com.vayunmathur.measure.platform.LevelUiState
import com.vayunmathur.measure.ui.components.LEVEL_TOLERANCE_DEG
import com.vayunmathur.measure.ui.components.LevelBubble
import kotlin.math.abs

private val LEVEL_WIDE_MAX_WIDTH = 960.dp
private val MIN_TOUCH_TARGET = 48.dp

@Composable
fun LevelContent(
    state: LevelUiState,
    actions: LevelActions,
    onOpenSettings: () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
) {
    val isLevel =
        if (state.isFlat) {
            abs(state.pitchDeg) < LEVEL_TOLERANCE_DEG && abs(state.rollDeg) < LEVEL_TOLERANCE_DEG
        } else {
            abs(state.edgeAngleDeg) < LEVEL_TOLERANCE_DEG
        }
    val useTwoPane = isExpandedWidth() || (isMediumWidth() && isCompactHeight())

    AppScaffold(
        title = stringResource(R.string.tool_level),
        actions = { IconButton(onClick = onOpenSettings) { IconSettings() } },
        bottomBar = bottomBar,
    ) { padding ->
        if (useTwoPane) {
            DesktopMaxWidthContainer(
                modifier = Modifier.padding(padding),
                maxWidth = LEVEL_WIDE_MAX_WIDTH,
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.weight(1.2f).fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        LevelBubble(
                            state = state,
                            modifier =
                                if (state.isFlat) {
                                    Modifier
                                        .fillMaxHeight()
                                        .aspectRatio(1f, matchHeightConstraintsFirst = true)
                                        .padding(16.dp)
                                } else {
                                    Modifier.fillMaxSize()
                                },
                        )
                    }
                    Column(
                        modifier = Modifier.weight(0.8f).verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        LevelReadoutHeader(state, isLevel)
                        LevelCalibrationControls(state, actions)
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                LevelReadoutHeader(state, isLevel)
                LevelBubble(
                    state = state,
                    modifier =
                        if (state.isFlat) {
                            Modifier
                                .weight(1f)
                                .aspectRatio(1f, matchHeightConstraintsFirst = true)
                                .padding(16.dp)
                        } else {
                            Modifier.fillMaxWidth().weight(1f)
                        },
                )
                LevelCalibrationControls(state, actions)
            }
        }
    }
}

@Composable
private fun LevelReadoutHeader(
    state: LevelUiState,
    isLevel: Boolean,
) {
    val levelStateLabel = stringResource(R.string.level_state_level)
    Text(
        if (state.isFlat) {
            "${Units.formatAngle(state.pitchDeg)} / ${Units.formatAngle(state.rollDeg)}"
        } else {
            Units.formatAngle(state.edgeAngleDeg)
        },
        style = MaterialTheme.typography.displaySmall,
        color =
            if (isLevel) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            Modifier.semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
                if (isLevel) stateDescription = levelStateLabel
            },
    )
    Text(
        if (state.isFlat) {
            stringResource(R.string.level_surface_level)
        } else {
            stringResource(state.orientation.labelRes())
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun LevelCalibrationControls(
    state: LevelUiState,
    actions: LevelActions,
) {
    OutlinedButton(
        onClick = {
            if (state.isCalibrated) actions.clearCalibration() else actions.calibrateZero()
        },
        modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
    ) {
        Text(
            stringResource(
                if (state.isCalibrated) {
                    R.string.level_clear_calibration
                } else {
                    R.string.level_set_zero
                },
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (state.isCalibrated) {
        Text(
            stringResource(R.string.level_zeroed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@StringRes
private fun HeldOrientation.labelRes(): Int =
    when (this) {
        HeldOrientation.Portrait -> R.string.level_orientation_portrait
        HeldOrientation.PortraitUpsideDown -> R.string.level_orientation_portrait_upside_down
        HeldOrientation.LandscapeLeft -> R.string.level_orientation_landscape_left
        HeldOrientation.LandscapeRight -> R.string.level_orientation_landscape_right
        HeldOrientation.Flat -> R.string.level_orientation_flat
    }
