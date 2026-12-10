package com.vayunmathur.games.kart.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.domain.TouchDriveState
import com.vayunmathur.games.kart.platform.KartGameActions
import com.vayunmathur.games.kart.platform.KartUiState
import com.vayunmathur.games.kart.platform.RacePhase
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.ExpandVisibility
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text

private val ACTION_BUTTON_MAX_WIDTH = 400.dp
private val COMPACT_CONTROLS_BREAKPOINT = 520.dp
private val TOUCH_TARGET_MIN = 48.dp

/**
 * The garage and the race, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`.
 */
@Composable
fun KartGameScreen(
    state: KartUiState,
    phase: RacePhase,
    actions: KartGameActions,
) {
    AppScaffold(
        title = state.cup?.let { stringResource(R.string.cup_title, it.name) }
            ?: stringResource(R.string.app_name),
        alignment = AppBarAlignment.Center,
        isRefreshing = phase is RacePhase.Lobby && state.cup == null,
        refreshEnabled = false,
    ) { padding ->
        // Only the garage and the results scroll. Countdown and the race itself
        // are the live race surface: a scrollable column there is a hazard while
        // racing (a stray swipe drags the viewport and HUD away mid-race), so
        // those phases get a fixed layout sized to the window instead.
        val scrollState = rememberScrollState()
        val scrollable = phase is RacePhase.Lobby || phase is RacePhase.Results
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .then(if (scrollable) Modifier.verticalScroll(scrollState) else Modifier)
                .padding(
                    horizontal = Spacing.md,
                    vertical = if (scrollable) Spacing.md else Spacing.sm,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (scrollable) Spacing.md else Spacing.sm),
        ) {
            when (val p = phase) {
                is RacePhase.Lobby -> LobbyBody(state, p, actions)
                is RacePhase.Countdown -> CountdownBody(p)
                is RacePhase.Racing -> RacingBody(p, actions)
                is RacePhase.Results -> ResultsBody(p, actions)
            }
        }
    }
}

@Composable
private fun LobbyBody(
    state: KartUiState,
    phase: RacePhase.Lobby,
    actions: KartGameActions,
) {
    val cup = state.cup
    if (cup == null) {
        Box(
            Modifier
                .fillMaxWidth()
                .padding(Spacing.xxl),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(R.string.garage_loading),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    } else {
        Column(
            Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(
                pluralStringResource(R.plurals.cup_tracks, cup.trackCount, cup.trackCount),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.progress.racesWon > 0) {
                Text(
                    pluralStringResource(R.plurals.races_won, state.progress.racesWon, state.progress.racesWon),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val seats = phase.lobby.slots.size
            if (seats > 0) {
                Text(
                    pluralStringResource(R.plurals.lobby_seats, seats, seats),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(
                        R.string.lobby_drivers,
                        phase.lobby.slots.joinToString(", ") { it.displayName },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                stringResource(R.string.lan_open_lobby),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Button(
                onClick = { actions.startRace() },
                modifier = Modifier.widthIn(max = ACTION_BUTTON_MAX_WIDTH).fillMaxWidth(),
            ) {
                Text(
                    stringResource(R.string.start_race),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.CountdownBody(phase: RacePhase.Countdown) {
    Box(
        Modifier.fillMaxWidth().weight(1f),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Text(
                "${phase.secondsLeft}",
                style = MaterialTheme.typography.displayLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(R.string.countdown_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ColumnScope.RacingBody(phase: RacePhase.Racing, actions: KartGameActions) {
    // The native 3D viewport sits behind the standings HUD. With no
    // libkart_engine it is never composed and the HUD is the whole screen;
    // in a @Preview (Layoutlib) a SurfaceView is a blank rect, so listing
    // images keep rendering the HUD exactly as before.
    // The viewport takes whatever height the HUD leaves (weight, not a fixed
    // height): the race layout never scrolls, so on a short landscape window
    // the 3D view shrinks instead of pushing the standings off-screen.
    if (com.vayunmathur.games.kart.util.KartNative.isAvailable) {
        AndroidView(
            factory = { ctx ->
                // No opaque background: a SurfaceView shows its Vulkan layer
                // through a transparent hole in the window.
                KartSurfaceView(ctx)
            },
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
    }
    val totalLaps = phase.totalLaps.coerceAtLeast(1)
    val currentLap = (phase.playerLap + 1).coerceIn(1, totalLaps)
    Text(
        stringResource(R.string.race_lap, currentLap, totalLaps),
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    val lastLap = phase.lastLapMs?.let(::formatLapTime)
    val bestLap = phase.bestLapMs?.let(::formatLapTime)
    ExpandVisibility(visible = lastLap != null || bestLap != null) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (lastLap != null) {
                Text(
                    stringResource(R.string.race_last_lap, lastLap),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            if (bestLap != null) {
                Text(
                    stringResource(R.string.race_best_lap, bestLap),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
    }
    // One line per kart (name beside its progress bar, not above it): the race
    // layout never scrolls, so the whole HUD has to fit the window height —
    // on a ~360dp landscape phone the stacked two-line rows pushed the last
    // places off-screen.
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        phase.order.forEachIndexed { place, id ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.race_place, place + 1, displayName(id, phase.names)),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(0.35f),
                )
                LinearProgressIndicator(
                    progress = { (phase.lapProgress[id] ?: 0f).coerceIn(0f, 1f) },
                    modifier = Modifier.weight(0.65f),
                )
            }
        }
    }
    TouchControls(actions)
}

/**
 * The on-screen driving controls: steering thumbs on the left, pedals and
 * drift/item on the right. In-screen state only — each press or release
 * reports the whole held state, and the race loop reads the latest sample.
 */
@Composable
private fun TouchControls(actions: KartGameActions) {
    var held by remember { mutableStateOf(TouchDriveState.RELEASED) }
    val currentActions by rememberUpdatedState(actions)
    fun update(transform: (TouchDriveState) -> TouchDriveState) {
        val next = transform(held)
        held = next
        currentActions.onTouchDrive(next)
    }
    DisposableEffect(Unit) {
        onDispose {
            if (held != TouchDriveState.RELEASED) {
                held = TouchDriveState.RELEASED
                currentActions.onTouchDrive(TouchDriveState.RELEASED)
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < COMPACT_CONTROLS_BREAKPOINT
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                TouchButton(stringResource(R.string.touch_left), held.steerLeft, compact) {
                    update { state -> state.copy(steerLeft = it) }
                }
                TouchButton(stringResource(R.string.touch_right), held.steerRight, compact) {
                    update { state -> state.copy(steerRight = it) }
                }
            }
            if (compact) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    horizontalAlignment = Alignment.End,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        TouchButton(stringResource(R.string.touch_drift), held.drift, compact = true) {
                            update { state -> state.copy(drift = it) }
                        }
                        TouchButton(stringResource(R.string.touch_item), held.item, compact = true) {
                            update { state -> state.copy(item = it) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        TouchButton(stringResource(R.string.touch_brake), held.brake, compact = true) {
                            update { state -> state.copy(brake = it) }
                        }
                        TouchButton(stringResource(R.string.touch_gas), held.gas, compact = true) {
                            update { state -> state.copy(gas = it) }
                        }
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    TouchButton(stringResource(R.string.touch_brake), held.brake, compact = false) {
                        update { state -> state.copy(brake = it) }
                    }
                    TouchButton(stringResource(R.string.touch_drift), held.drift, compact = false) {
                        update { state -> state.copy(drift = it) }
                    }
                    TouchButton(stringResource(R.string.touch_item), held.item, compact = false) {
                        update { state -> state.copy(item = it) }
                    }
                    TouchButton(stringResource(R.string.touch_gas), held.gas, compact = false) {
                        update { state -> state.copy(gas = it) }
                    }
                }
            }
        }
    }
}

/** One hold-to-drive button: held from press until release, never a click. */
@Composable
private fun TouchButton(
    label: String,
    held: Boolean,
    compact: Boolean,
    onHold: (Boolean) -> Unit,
) {
    val currentOnHold by rememberUpdatedState(onHold)
    Box(
        Modifier
            .widthIn(min = TOUCH_TARGET_MIN)
            .heightIn(min = TOUCH_TARGET_MIN)
            .background(
                if (held) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceVariant,
                RoundedCornerShape(Spacing.sm),
            )
            .pointerInput(label) {
                detectTapGestures(onPress = {
                    currentOnHold(true)
                    try {
                        tryAwaitRelease()
                    } finally {
                        currentOnHold(false)
                    }
                })
            }
            .padding(
                horizontal = if (compact) Spacing.sm else Spacing.md,
                vertical = Spacing.sm,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = if (held) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Format a lap time as m:ss.mmm, e.g. 0:24.318. Null-safe at the call site: only called non-null. */
private fun formatLapTime(ms: Long): String {
    val total = ms.coerceAtLeast(0L)
    val minutes = total / 60_000
    val seconds = (total % 60_000) / 1_000
    val millis = total % 1_000
    return "$minutes:%02d.%03d".format(java.util.Locale.US, seconds, millis)
}

/** Short label for a seat: players keep their join name, AI karts show as rivals. */
@Composable
private fun displayName(id: String, names: Map<String, String> = emptyMap()): String =
    if (id.startsWith("ai-")) {
        stringResource(R.string.driver_rival, id.removePrefix("ai-"))
    } else {
        names[id] ?: stringResource(R.string.driver_you)
    }

@Composable
private fun ResultsBody(phase: RacePhase.Results, actions: KartGameActions) {
    Column(
        Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Text(
            stringResource(R.string.results_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        phase.order.forEachIndexed { place, id ->
            Text(
                stringResource(R.string.race_place, place + 1, displayName(id, phase.names)),
                style = MaterialTheme.typography.bodyMedium,
                color = if (id == phase.winner) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        OutlinedButton(
            onClick = { actions.backToLobby() },
            modifier = Modifier.widthIn(max = ACTION_BUTTON_MAX_WIDTH).fillMaxWidth(),
        ) {
            Text(
                stringResource(R.string.back_to_lobby),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
