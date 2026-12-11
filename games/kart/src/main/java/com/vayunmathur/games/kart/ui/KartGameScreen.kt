package com.vayunmathur.games.kart.ui

import android.content.res.Configuration
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.data.KartCup
import com.vayunmathur.games.kart.domain.LanSanitizer
import com.vayunmathur.games.kart.platform.KartGameActions
import com.vayunmathur.games.kart.platform.KartUiState
import com.vayunmathur.games.kart.platform.RacePhase
import com.vayunmathur.games.kart.util.KartNative
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExpandVisibility
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.library.ui.paneContentMargin
import kotlin.math.roundToInt

private const val TAG = "KartGameScreen"
private val ACTION_BUTTON_MAX_WIDTH = 400.dp
private val WIDE_CONTENT_MAX_WIDTH = 880.dp
private val TOUCH_TARGET_MIN = 48.dp
private val TV_OVERSCAN_HORIZONTAL = 48.dp
private val TV_OVERSCAN_VERTICAL = 27.dp

/**
 * The garage and the race, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`.
 *
 * Adapts across phone portrait, landscape phone, tablet/foldable, and TV screens using
 * [isExpandedWidth], [isMediumWidth], [isCompactHeight], [DesktopMaxWidthContainer],
 * [paneContentMargin], TV overscan padding, and D-pad initial focus.
 */
@Composable
fun KartGameScreen(
    state: KartUiState,
    phase: RacePhase,
    actions: KartGameActions,
) {
    val isTelevision =
        (LocalConfiguration.current.uiMode and Configuration.UI_MODE_TYPE_MASK) ==
            Configuration.UI_MODE_TYPE_TELEVISION
    val expandedWidth = isExpandedWidth()
    val compactHeight = isCompactHeight()
    val useWideLayout = expandedWidth || (isMediumWidth() && compactHeight)
    val horizontalPadding = if (isTelevision) TV_OVERSCAN_HORIZONTAL else paneContentMargin()

    AppScaffold(
        title =
            state.cup?.let { stringResource(R.string.cup_title, it.name) }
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
        val verticalPadding =
            when {
                isTelevision -> TV_OVERSCAN_VERTICAL
                scrollable -> Spacing.md
                else -> Spacing.sm
            }
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .then(if (scrollable) Modifier.verticalScroll(scrollState) else Modifier)
                .padding(horizontal = horizontalPadding, vertical = verticalPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (scrollable) Spacing.md else Spacing.sm),
        ) {
            when (val p = phase) {
                is RacePhase.Lobby ->
                    LobbyBody(
                        state = state,
                        phase = p,
                        actions = actions,
                        useWideLayout = useWideLayout,
                        isTelevision = isTelevision,
                    )
                is RacePhase.Countdown -> CountdownBody(p)
                is RacePhase.Racing ->
                    RacingBody(
                        phase = p,
                        actions = actions,
                        sideBySideViewport = expandedWidth && !compactHeight && KartNative.isAvailable,
                    )
                is RacePhase.Results ->
                    ResultsBody(
                        phase = p,
                        actions = actions,
                        useWideLayout = useWideLayout,
                        isTelevision = isTelevision,
                    )
            }
        }
    }
}

@Composable
private fun LobbyBody(
    state: KartUiState,
    phase: RacePhase.Lobby,
    actions: KartGameActions,
    useWideLayout: Boolean,
    isTelevision: Boolean,
) {
    val cup = state.cup
    if (cup == null) {
        DesktopMaxWidthContainer {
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
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        return
    }
    val focusRequester = remember { FocusRequester() }
    RequestInitialFocusIfNonTouch(focusRequester, isTelevision)
    val maxWidth = if (useWideLayout) WIDE_CONTENT_MAX_WIDTH else DesktopContentMaxWidth
    DesktopMaxWidthContainer(maxWidth = maxWidth) {
        if (useWideLayout) {
            Row(
                Modifier.fillMaxWidth().focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xl),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CupSummaryColumn(
                    cup = cup,
                    racesWon = state.progress.racesWon,
                    modifier = Modifier.weight(1f),
                )
                LobbyActionColumn(
                    phase = phase,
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
                CupSummaryColumn(cup = cup, racesWon = state.progress.racesWon)
                LobbyActionColumn(
                    phase = phase,
                    actions = actions,
                    focusRequester = focusRequester,
                )
            }
        }
    }
}

@Composable
private fun CupSummaryColumn(
    cup: KartCup,
    racesWon: Int,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Text(
            pluralStringResource(R.plurals.cup_tracks, cup.trackCount, cup.trackCount),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        if (racesWon > 0) {
            Text(
                pluralStringResource(R.plurals.races_won, racesWon, racesWon),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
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
) {
    val fallbackDriver = stringResource(R.string.driver_you)
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        val seats = phase.lobby.slots.size
        if (seats > 0) {
            Text(
                pluralStringResource(R.plurals.lobby_seats, seats, seats),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val driverNames =
                phase.lobby.slots.joinToString(", ") { slot ->
                    LanSanitizer.sanitizeDisplayName(slot.displayName, fallback = fallbackDriver)
                }
            Text(
                stringResource(R.string.lobby_drivers, driverNames),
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
private fun ColumnScope.CountdownBody(phase: RacePhase.Countdown) {
    val hint = stringResource(R.string.countdown_hint)
    val announcement = stringResource(R.string.countdown_announcement, phase.secondsLeft, hint)
    Box(
        Modifier
            .widthIn(max = DesktopContentMaxWidth)
            .fillMaxWidth()
            .weight(1f),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            modifier =
                Modifier.semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Assertive
                    contentDescription = announcement
                },
        ) {
            Text(
                "${phase.secondsLeft}",
                style = MaterialTheme.typography.displayLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                hint,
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
private fun ColumnScope.RacingBody(
    phase: RacePhase.Racing,
    actions: KartGameActions,
    sideBySideViewport: Boolean,
) {
    // The native 3D viewport sits behind or beside the standings HUD. With no
    // libkart_engine it is never composed and the HUD is the whole screen;
    // in a @Preview (Layoutlib) a SurfaceView is a blank rect, so listing
    // images keep rendering the HUD exactly as before.
    if (sideBySideViewport) {
        Row(
            Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AndroidView(
                factory = { ctx -> KartSurfaceView(ctx) },
                modifier = Modifier.weight(0.62f).fillMaxSize(),
            )
            RaceHudPanel(
                phase = phase,
                modifier = Modifier.weight(0.38f),
            )
        }
    } else {
        if (KartNative.isAvailable) {
            AndroidView(
                factory = { ctx ->
                    // No opaque background: a SurfaceView shows its Vulkan layer
                    // through a transparent hole in the window.
                    KartSurfaceView(ctx)
                },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
        RaceHudPanel(
            phase = phase,
            modifier = Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth(),
        )
    }
    KartTouchControls(actions)
}

@Composable
private fun RaceHudPanel(
    phase: RacePhase.Racing,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        val totalLaps = phase.totalLaps.coerceAtLeast(1)
        val currentLap = (phase.playerLap + 1).coerceIn(1, totalLaps)
        Text(
            stringResource(R.string.race_lap, currentLap, totalLaps),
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
                val rawProgress = phase.lapProgress[id] ?: 0f
                val progress = if (rawProgress.isFinite()) rawProgress.coerceIn(0f, 1f) else 0f
                val percent = (progress * 100f).roundToInt().coerceIn(0, 100)
                val progressState = stringResource(R.string.race_lap_percent, percent)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) {
                            stateDescription = progressState
                        },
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
                        progress = { progress },
                        modifier = Modifier.weight(0.65f).clearAndSetSemantics {},
                    )
                }
            }
        }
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

/** Short label for a seat: players keep their sanitized join name, AI karts show as rivals. */
@Composable
private fun displayName(
    id: String,
    names: Map<String, String> = emptyMap(),
): String =
    if (id.startsWith("ai-")) {
        stringResource(R.string.driver_rival, id.removePrefix("ai-"))
    } else {
        val fallback = stringResource(R.string.driver_you)
        names[id]?.let { LanSanitizer.sanitizeDisplayName(it, fallback = fallback) } ?: fallback
    }

@Composable
private fun ResultsBody(
    phase: RacePhase.Results,
    actions: KartGameActions,
    useWideLayout: Boolean,
    isTelevision: Boolean,
) {
    val focusRequester = remember { FocusRequester() }
    RequestInitialFocusIfNonTouch(focusRequester, isTelevision)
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
                stringResource(R.string.race_place, place + 1, displayName(id, phase.names)),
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
private fun RequestInitialFocusIfNonTouch(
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
