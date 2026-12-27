package com.vayunmathur.games.kart.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.platform.KartGameActions
import com.vayunmathur.games.kart.platform.KartUiState
import com.vayunmathur.games.kart.platform.RacePhase
import com.vayunmathur.games.kart.util.KartNative
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.library.ui.paneContentMargin

private val TV_OVERSCAN_HORIZONTAL = 48.dp
private val TV_OVERSCAN_VERTICAL = 27.dp

/**
 * The garage and the race, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`.
 *
 * Adapts across phone portrait, landscape phone, tablet/foldable, and TV screens using
 * [isExpandedWidth], [isMediumWidth], [isCompactHeight], [paneContentMargin], and TV overscan
 * padding.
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
        val scrollState = rememberScrollState()
        val scrollable = phase is RacePhase.Lobby || phase is RacePhase.Results
        val verticalPadding = if (isTelevision) TV_OVERSCAN_VERTICAL else Spacing.sm
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .then(if (scrollable) Modifier.verticalScroll(scrollState) else Modifier)
                .padding(horizontal = horizontalPadding, vertical = verticalPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            when (val p = phase) {
                is RacePhase.Lobby ->
                    KartLobbyBody(
                        state = state,
                        phase = p,
                        actions = actions,
                        useWideLayout = useWideLayout,
                        isTelevision = isTelevision,
                    )
                is RacePhase.Countdown ->
                    KartCountdownBody(
                        phase = p,
                        modifier = Modifier.weight(1f),
                    )
                is RacePhase.Racing ->
                    RacingBody(
                        phase = p,
                        actions = actions,
                        isTelevision = isTelevision,
                        sideBySideViewport = expandedWidth && !compactHeight && KartNative.isAvailable,
                    )
                is RacePhase.Results ->
                    KartResultsBody(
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
private fun ColumnScope.RacingBody(
    phase: RacePhase.Racing,
    actions: KartGameActions,
    isTelevision: Boolean,
    sideBySideViewport: Boolean,
) {
    val splitScreen = phase.humanPlayers.size >= 2
    if (splitScreen) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            if (KartNative.isAvailable) {
                AndroidView(
                    factory = { ctx -> KartSurfaceView(ctx) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            KartSplitScreenOverlay(phase = phase, modifier = Modifier.fillMaxSize())
            if (phase.isPaused) KartPauseOverlay(actions = actions)
        }
        return
    }
    Box(Modifier.fillMaxWidth().weight(1f)) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            if (sideBySideViewport) {
                Row(
                    Modifier.fillMaxWidth().weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AndroidView(
                        factory = { ctx -> KartSurfaceView(ctx) },
                        modifier = Modifier.weight(0.60f).fillMaxSize(),
                    )
                    KartRaceHud(
                        phase = phase,
                        modifier = Modifier.weight(0.40f),
                    )
                }
            } else {
                if (KartNative.isAvailable) {
                    AndroidView(
                        factory = { ctx -> KartSurfaceView(ctx) },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                }
                KartRaceHud(
                    phase = phase,
                    modifier = Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth(),
                )
            }
            if (!isTelevision) KartTouchControls(actions)
        }
        if (phase.isPaused) KartPauseOverlay(actions = actions)
    }
}
