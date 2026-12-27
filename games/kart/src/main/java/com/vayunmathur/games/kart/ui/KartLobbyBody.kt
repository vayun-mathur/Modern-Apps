package com.vayunmathur.games.kart.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.domain.KartRules
import com.vayunmathur.games.kart.domain.LanSanitizer
import com.vayunmathur.games.kart.platform.KartGameActions
import com.vayunmathur.games.kart.platform.KartUiState
import com.vayunmathur.games.kart.platform.RacePhase
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text

private const val TAG = "KartLobbyBody"
private val ACTION_BUTTON_MAX_WIDTH = 400.dp
private val WIDE_CONTENT_MAX_WIDTH = 920.dp
private val TOUCH_TARGET_MIN = 48.dp

/**
 * Garage & pre-race lobby: pairs [KartSetupSelectors], [KartBuilderPanel], LAN status,
 * and `Start Race` adaptively across phone, tablet, foldable, and TV.
 */
@Composable
fun KartLobbyBody(
    state: KartUiState,
    phase: RacePhase.Lobby,
    actions: KartGameActions,
    useWideLayout: Boolean,
    isTelevision: Boolean,
) {
    val cup = state.cup
    if (cup == null) {
        LobbyLoadingBox()
        return
    }
    val selectedTrack =
        state.selectedTrack ?: KartRules.trackAt(cup.id, state.progress.selectedTrack)
    val focusRequester = remember { FocusRequester() }
    RequestLobbyFocus(focusRequester, isTelevision)
    val maxWidth = if (useWideLayout) WIDE_CONTENT_MAX_WIDTH else DesktopContentMaxWidth

    DesktopMaxWidthContainer(maxWidth = maxWidth) {
        if (useWideLayout) {
            Row(
                Modifier.fillMaxWidth().focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
                verticalAlignment = Alignment.Top,
            ) {
                KartSetupSelectors(
                    cup = cup,
                    selectedTrack = selectedTrack,
                    speedClass = state.speedClass,
                    progress = state.progress,
                    actions = actions,
                    modifier = Modifier.weight(1.1f),
                )
                Column(
                    Modifier.weight(0.9f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    LobbyActionColumn(
                        phase = phase,
                        actions = actions,
                        focusRequester = focusRequester,
                        showTvSlots = isTelevision || phase.lobby.slots.size >= 2,
                    )
                    KartBuilderPanel(
                        build = state.progress.build,
                        actions = actions,
                        activeYuuName = state.activeYuuName,
                    )
                }
            }
        } else {
            Column(
                Modifier.fillMaxWidth().focusGroup(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                LobbyActionColumn(
                    phase = phase,
                    actions = actions,
                    focusRequester = focusRequester,
                    showTvSlots = isTelevision || phase.lobby.slots.size >= 2,
                )
                KartSetupSelectors(
                    cup = cup,
                    selectedTrack = selectedTrack,
                    speedClass = state.speedClass,
                    progress = state.progress,
                    actions = actions,
                )
                KartBuilderPanel(
                    build = state.progress.build,
                    actions = actions,
                    activeYuuName = state.activeYuuName,
                )
            }
        }
    }
}

@Composable
private fun LobbyLoadingBox() {
    DesktopMaxWidthContainer {
        Box(
            Modifier.fillMaxWidth().padding(Spacing.xxl),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(R.string.garage_loading),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

@Composable
private fun LobbyActionColumn(
    phase: RacePhase.Lobby,
    actions: KartGameActions,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    showTvSlots: Boolean = false,
) {
    val fallbackDriver = stringResource(R.string.driver_you)
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (showTvSlots) {
            KartTvLobbySlots(lobby = phase.lobby)
        }
        val seats = phase.lobby.slots.size
        if (seats > 0) {
            val driverNames =
                phase.lobby.slots.joinToString(", ") { slot ->
                    LanSanitizer.sanitizeDisplayName(slot.displayName, fallback = fallbackDriver)
                }
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    pluralStringResource(R.plurals.lobby_seats, seats, seats),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.lobby_drivers, driverNames),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            stringResource(R.string.lan_open_lobby),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Button(
            onClick = { actions.startRace() },
            modifier =
                Modifier
                    .widthIn(max = ACTION_BUTTON_MAX_WIDTH)
                    .heightIn(min = TOUCH_TARGET_MIN)
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
        ) {
            Text(
                stringResource(R.string.start_race),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RequestLobbyFocus(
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
