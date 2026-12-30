package com.vayunmathur.recorder.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Motion
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.animatedFloat
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.domain.formatRecordingTimer
import com.vayunmathur.recorder.platform.ActiveRecordingActions
import com.vayunmathur.recorder.platform.ActiveRecordingUiState
import com.vayunmathur.recorder.ui.components.RecordButton
import com.vayunmathur.recorder.ui.components.RecordButtonColor
import com.vayunmathur.recorder.ui.components.RecordingWaveform

/**
 * Dedicated full-screen active recording screen: pulsing red live status pill in the top bar,
 * large tabular-figure elapsed timer, centerpiece live scrolling audio waveform, and the
 * bottom-anchored centered fixed-red circular stop button. Stateless so previews render it directly.
 */
@Composable
fun ActiveRecordingScreen(
    state: ActiveRecordingUiState,
    actions: ActiveRecordingActions,
) {
    val formattedElapsed = formatRecordingTimer(state.elapsedMs)
    val elapsedDescription = stringResource(R.string.elapsed_time_description, formattedElapsed)
    val pulsePhaseDim = state.isRecording && (state.elapsedMs / PULSE_HALF_PERIOD_MS) % 2L == 1L
    val dotAlpha =
        animatedFloat(
            target = if (pulsePhaseDim) PULSE_MIN_ALPHA else 1f,
            spec = Motion.over(PULSE_HALF_PERIOD_MS.toInt()),
        )

    AppScaffold(
        title = {
            RecordingStatusPill(dotAlpha = dotAlpha)
        },
        onNavigateBack = actions::back,
        alignment = AppBarAlignment.Center,
    ) { pad ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(pad)) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = Spacing.lg, vertical = Spacing.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(Spacing.md))
                Text(
                    text = formattedElapsed,
                    style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { contentDescription = elapsedDescription },
                )
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(WAVEFORM_CARD_CORNER),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border =
                            BorderStroke(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = WAVEFORM_BORDER_ALPHA),
                            ),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(WAVEFORM_CARD_HEIGHT),
                    ) {
                        RecordingWaveform(
                            levels = state.waveformLevels,
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = Spacing.md, vertical = Spacing.lg),
                        )
                    }
                }
                Box(
                    modifier = Modifier.padding(top = Spacing.lg, bottom = Spacing.md),
                    contentAlignment = Alignment.Center,
                ) {
                    RecordButton(
                        isRecording = true,
                        onClick = actions::stop,
                    )
                }
            }
        }
    }
}

@Composable
private fun RecordingStatusPill(dotAlpha: Float) {
    Surface(
        shape = CircleShape,
        color = RecordButtonColor.copy(alpha = PILL_CONTAINER_ALPHA),
        border = BorderStroke(1.dp, RecordButtonColor.copy(alpha = PILL_BORDER_ALPHA)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(LIVE_DOT_SIZE)
                        .alpha(dotAlpha)
                        .background(RecordButtonColor, CircleShape)
                        .clearAndSetSemantics {},
            )
            Text(
                text = stringResource(R.string.recording),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier.semantics {
                        heading()
                        liveRegion = LiveRegionMode.Polite
                    },
            )
        }
    }
}

private const val PULSE_HALF_PERIOD_MS = 700L
private const val PULSE_MIN_ALPHA = 0.35f
private const val PILL_CONTAINER_ALPHA = 0.14f
private const val PILL_BORDER_ALPHA = 0.32f
private const val WAVEFORM_BORDER_ALPHA = 0.55f
private val LIVE_DOT_SIZE = 10.dp
private val WAVEFORM_CARD_CORNER = 28.dp
private val WAVEFORM_CARD_HEIGHT = 220.dp
