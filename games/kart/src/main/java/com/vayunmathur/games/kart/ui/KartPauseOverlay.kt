package com.vayunmathur.games.kart.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.platform.KartGameActions
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text

private const val TAG = "KartPauseOverlay"
private val PAUSE_SCRIM = Color(0xB80B0E14)
private val PAUSE_CARD_MAX_WIDTH = 340.dp
private val BUTTON_MIN_HEIGHT = 48.dp

/**
 * Pause overlay triggered by hardware controller `Start` or `:games:hub` phone `Pause`.
 * D-pad focusable for Android TV and touch-friendly on phones/tablets.
 */
@Composable
fun KartPauseOverlay(
    actions: KartGameActions,
    modifier: Modifier = Modifier,
) {
    val resumeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        try {
            resumeFocus.requestFocus()
        } catch (e: IllegalStateException) {
            Log.status(TAG, "Pause resume focus requester not yet attached", e)
        }
    }
    Box(
        modifier = modifier.fillMaxSize().background(PAUSE_SCRIM),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier =
                Modifier
                    .widthIn(max = PAUSE_CARD_MAX_WIDTH)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(Spacing.md))
                    .padding(Spacing.lg)
                    .focusGroup(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Text(
                text = stringResource(R.string.race_paused),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Button(
                onClick = { actions.togglePause() },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = BUTTON_MIN_HEIGHT)
                        .focusRequester(resumeFocus),
            ) {
                Text(stringResource(R.string.race_resume))
            }
            OutlinedButton(
                onClick = { actions.backToLobby() },
                modifier = Modifier.fillMaxWidth().heightIn(min = BUTTON_MIN_HEIGHT),
            ) {
                Text(stringResource(R.string.back_to_lobby))
            }
        }
    }
}
