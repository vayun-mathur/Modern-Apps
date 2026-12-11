package com.vayunmathur.maps.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.ExtendedFloatingActionButton
import com.vayunmathur.library.ui.IconCompass
import com.vayunmathur.library.ui.IconLocationOn
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SmallFloatingActionButton
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.maps.R
import com.vayunmathur.maps.data.PostedLimit
import com.vayunmathur.maps.domain.RouteService
import com.vayunmathur.maps.platform.NavigationSessionManager
import com.vayunmathur.maps.ui.nav.ArrivalSummary
import com.vayunmathur.maps.ui.nav.ManeuverBanner
import com.vayunmathur.maps.ui.nav.NavigationEtaStrip
import com.vayunmathur.maps.ui.nav.NavigationFailureCard
import com.vayunmathur.maps.ui.nav.NavigationStatusCard
import com.vayunmathur.maps.ui.nav.SpeedWidget
import com.vayunmathur.maps.ui.nav.StepsSheet
import com.vayunmathur.maps.ui.theme.MapChromeMetrics

/**
 * Full-screen overlay drawn on top of [VectorMap][com.vayunmathur.library.map.VectorMap] while navigation is
 * active. Renders a rich driving UI on top of MA's existing nav
 * session: a maneuver banner (with lane guidance + route shields), a
 * speedometer with posted-limit badge, an expandable step list, the bottom ETA
 * strip, nav controls (recenter + north-up compass toggle), and an
 * arrival/failure card for terminal states.
 *
 * Hidden when state is [NavigationSessionManager.NavState.Idle].
 */
@Composable
fun NavigationOverlay(
    navState: NavigationSessionManager.NavState,
    steps: List<RouteService.Step>,
    autoFollow: Boolean,
    onRecenter: () -> Unit,
    onDismissArrival: () -> Unit,
    modifier: Modifier = Modifier,
    postedLimit: PostedLimit? = null,
    northUp: Boolean = false,
    onToggleNorthUp: () -> Unit = {},
    destinationName: String? = null,
    darkBasemap: Boolean = false,
    route: RouteService.Route? = null,
    onRequestEndTrip: () -> Unit = {},
) {
    if (navState is NavigationSessionManager.NavState.Idle) return

    var showSteps by rememberSaveable { mutableStateOf(false) }
    val wide = isExpandedWidth()
    val cardWidthModifier = if (wide) Modifier.widthIn(max = WIDE_NAV_CARD_MAX_WIDTH) else Modifier

    Box(modifier.fillMaxSize()) {
        // ---- Top maneuver banner / status ----
        when (navState) {
            is NavigationSessionManager.NavState.Navigating -> {
                ManeuverBanner(
                    progress = navState.progress,
                    steps = steps,
                    modifier = Modifier.align(Alignment.TopCenter).then(cardWidthModifier).navTopSlot(),
                )
            }
            NavigationSessionManager.NavState.Starting -> {
                NavigationStatusCard(
                    text = stringResource(R.string.nav_status_starting),
                    showProgress = true,
                    modifier = Modifier.align(Alignment.TopCenter).then(cardWidthModifier).navTopSlot(),
                )
            }
            NavigationSessionManager.NavState.Recalculating -> {
                NavigationStatusCard(
                    text = stringResource(R.string.nav_off_route),
                    showProgress = true,
                    modifier = Modifier.align(Alignment.TopCenter).then(cardWidthModifier).navTopSlot(),
                )
            }
            is NavigationSessionManager.NavState.Failed -> {
                NavigationFailureCard(
                    reason = navState.reason,
                    onDismiss = onDismissArrival,
                    modifier = Modifier.align(Alignment.TopCenter).then(cardWidthModifier).navTopSlot(),
                )
            }
            else -> {}
        }

        // ---- Right-edge nav controls (compass north-up toggle + recenter) ----
        if (navState is NavigationSessionManager.NavState.Navigating) {
            val compassLabel =
                stringResource(
                    if (northUp) R.string.nav_compass_north_up else R.string.nav_compass_heading_up,
                )
            Column(
                modifier =
                    Modifier
                        .align(Alignment.CenterEnd)
                        .padding(MapChromeMetrics.chromeMargin),
                verticalArrangement = Arrangement.spacedBy(MapChromeMetrics.fabSpacing),
                horizontalAlignment = Alignment.End,
            ) {
                SmallFloatingActionButton(
                    onClick = onToggleNorthUp,
                    modifier =
                        Modifier.semantics {
                            contentDescription = compassLabel
                            role = Role.Switch
                            toggleableState = ToggleableState(northUp)
                        },
                ) {
                    IconCompass(
                        tint =
                            if (northUp) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                    )
                }
                if (!autoFollow) {
                    ExtendedFloatingActionButton(
                        onClick = onRecenter,
                        icon = { IconLocationOn() },
                        text = { Text(stringResource(R.string.nav_action_recenter)) },
                    )
                }
            }
        }

        // ---- Speedometer + posted-limit badge (bottom-left, above ETA) ----
        if (navState is NavigationSessionManager.NavState.Navigating) {
            SpeedWidget(
                speedMps = navState.progress.speedMps,
                postedLimit = postedLimit,
                darkBasemap = darkBasemap,
                modifier =
                    Modifier
                        .align(Alignment.BottomStart)
                        .windowInsetsPadding(WindowInsets.systemBars)
                        .padding(
                            start = MapChromeMetrics.chromeMargin,
                            bottom = MapChromeMetrics.aboveEtaStrip,
                        ),
            )
        }

        // ---- Expandable full step list ----
        if (showSteps && navState is NavigationSessionManager.NavState.Navigating) {
            StepsSheet(
                steps = steps,
                currentStepIndex = navState.progress.currentStepIndex,
                onClose = { showSteps = false },
                route = route,
                // Insets before the clearance padding, matching the speedometer above. The
                // two were in opposite orders, which shifted them apart by the nav-bar
                // height on top of the clearance they already disagreed on.
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .then(cardWidthModifier)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.systemBars)
                        .padding(bottom = MapChromeMetrics.aboveEtaStripTight),
            )
        }

        // ---- Bottom ETA strip / arrival card ----
        when (navState) {
            is NavigationSessionManager.NavState.Navigating -> {
                NavigationEtaStrip(
                    progress = navState.progress,
                    showSteps = showSteps,
                    onEndTrip = onRequestEndTrip,
                    onToggleSteps = { showSteps = !showSteps },
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .then(cardWidthModifier)
                            .fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.systemBars),
                )
            }
            NavigationSessionManager.NavState.Arrived -> {
                ArrivalSummary(
                    onDismiss = onDismissArrival,
                    destinationName = destinationName,
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .then(cardWidthModifier)
                            .fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.systemBars)
                            .padding(MapChromeMetrics.chromeMargin),
                )
            }
            else -> {}
        }
    }
}

/** Max width for floating navigation cards on expanded (tablet/desktop) displays. */
private val WIDE_NAV_CARD_MAX_WIDTH = 480.dp

/**
 * The top status slot: whichever single card the nav state calls for, tucked under the status
 * bar. One function because all four callers want byte-identical geometry — they were four
 * copies of the same chain, which is how they would have drifted apart.
 */
@Composable
private fun Modifier.navTopSlot(): Modifier =
    this
        .windowInsetsPadding(WindowInsets.statusBars)
        .padding(horizontal = Spacing.md, vertical = Spacing.sm)
