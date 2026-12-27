package com.vayunmathur.games.kart.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.domain.LanSanitizer
import com.vayunmathur.games.kart.platform.KartGameActions
import com.vayunmathur.games.kart.platform.RacePhase
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text

private const val TAG = "KartResultsBody"
private val ACTION_BUTTON_MAX_WIDTH = 400.dp
private val WIDE_CONTENT_MAX_WIDTH = 880.dp
private val TOUCH_TARGET_MIN = 48.dp

/** Final standings screen shown once the checkered flag drops. */
@Composable
fun KartResultsBody(
    phase: RacePhase.Results,
    actions: KartGameActions,
    useWideLayout: Boolean,
    isTelevision: Boolean,
) {
    val focusRequester = remember { FocusRequester() }
    RequestResultsFocus(focusRequester, isTelevision)
    val maxWidth = if (useWideLayout) WIDE_CONTENT_MAX_WIDTH else DesktopContentMaxWidth

    DesktopMaxWidthContainer(maxWidth = maxWidth) {
        if (useWideLayout) {
            Row(
                Modifier.fillMaxWidth().focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xl),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ResultsStandingsColumn(phase = phase, modifier = Modifier.weight(1f))
                ResultsActionButton(
                    actions = actions,
                    focusRequester = focusRequester,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            Column(
                Modifier.fillMaxWidth().focusGroup(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                ResultsStandingsColumn(phase = phase)
                ResultsActionButton(actions = actions, focusRequester = focusRequester)
            }
        }
    }
}

@Composable
private fun ResultsStandingsColumn(
    phase: RacePhase.Results,
    modifier: Modifier = Modifier,
) {
    val winnerState = stringResource(R.string.results_winner_state)
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Text(
            stringResource(R.string.results_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
        )
        phase.order.forEachIndexed { place, id ->
            val isWinner = id == phase.winner
            val color =
                if (isWinner) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            Text(
                stringResource(R.string.race_place, place + 1, resultsDriverName(id, phase.names)),
                style = MaterialTheme.typography.bodyMedium,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    if (isWinner) {
                        Modifier.semantics { stateDescription = winnerState }
                    } else {
                        Modifier
                    },
            )
        }
    }
}

@Composable
private fun ResultsActionButton(
    actions: KartGameActions,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        OutlinedButton(
            onClick = { actions.backToLobby() },
            modifier =
                Modifier
                    .widthIn(max = ACTION_BUTTON_MAX_WIDTH)
                    .heightIn(min = TOUCH_TARGET_MIN)
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
        ) {
            Text(
                stringResource(R.string.back_to_lobby),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun resultsDriverName(
    id: String,
    names: Map<String, String>,
): String =
    if (id.startsWith("ai-")) {
        stringResource(R.string.driver_rival, id.removePrefix("ai-"))
    } else {
        val fallback = stringResource(R.string.driver_you)
        names[id]?.let { LanSanitizer.sanitizeDisplayName(it, fallback = fallback) } ?: fallback
    }

@Composable
private fun RequestResultsFocus(
    focusRequester: FocusRequester,
    isTelevision: Boolean,
) {
    val inputMode = LocalInputModeManager.current.inputMode
    val shouldFocus = isTelevision || inputMode == InputMode.Keyboard
    LaunchedEffect(shouldFocus) {
        if (!shouldFocus) return@LaunchedEffect
        try {
            focusRequester.requestFocus()
        } catch (e: IllegalStateException) {
            Log.status(TAG, "Initial D-pad focus requester not attached yet", e)
        }
    }
}
