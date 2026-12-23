package com.vayunmathur.auto.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.CarLauncherState
import com.vayunmathur.auto.platform.DiscoveredApp
import com.vayunmathur.library.ui.IconApps
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.IconDashboard
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.ui.Surface

/** State for the adaptive Coolwalk navigation rail (`gh_coolwalk_[vertical_]facet_bar.xml`). */
@Immutable
data class CarRailState(
    val pinned: List<DiscoveredApp> = emptyList(),
    val selectedId: String? = null,
    val inAppLauncher: Boolean = false,
    val vertical: Boolean = false,
    val unreadMessageCount: Int = 0,
    val ongoingWidget: CarRailWidgetModel? = null,
)

/** Callbacks emitted by the adaptive Coolwalk navigation rail. */
@Immutable
data class CarRailCallbacks(
    val onToggleHome: () -> Unit = {},
    val onPin: (String) -> Unit = {},
    val onStatusClick: () -> Unit = {},
    val widgetCallbacks: CarRailWidgetCallbacks = CarRailWidgetCallbacks(),
)

/**
 * Adaptive Coolwalk navigation rail:
 * - Compact displays (`800x480`): horizontal bottom rail (`gh_coolwalk_facet_bar.xml`)
 *   with Launcher/Dashboard toggle | 4 circular hotseat icons (+ optional ongoing
 *   [CarRailWidget] pill) | clickable status bar cluster.
 * - Widescreen displays (`widthDp >= 880dp`, aspect `>= 1.67`): vertical left
 *   driver-side rail (`gh_coolwalk_vertical_facet_bar.xml`) with status bar at
 *   top, hotseat icons centered, and Launcher/Dashboard toggle at bottom-left.
 */
@Composable
fun LauncherBottomBar(
    state: CarRailState,
    callbacks: CarRailCallbacks,
    modifier: Modifier = Modifier,
) {
    val status by CarLauncherState.phoneStatus.collectAsStateWithLifecycle()
    val visibleDock = computeVisibleDock(state.pinned, state.selectedId)

    // The Coolwalk navigation rail is always dark (`#000000`) in both day and
    // night modes, matching stock Android Auto 18.3.
    CompositionLocalProvider(LocalCarPalette provides CoolwalkDarkPalette) {
        Surface(
            modifier = modifier,
            color = CoolwalkDarkPalette.backdrop,
        ) {
            if (state.vertical) {
                VerticalRailLayout(
                    state = state,
                    callbacks = callbacks,
                    visibleDock = visibleDock,
                    status = status,
                )
            } else {
                HorizontalRailLayout(
                    state = state,
                    callbacks = callbacks,
                    visibleDock = visibleDock,
                    status = status,
                )
            }
        }
    }
}

/** Compatibility overload used by existing unit tests and single-bar callers. */
@Composable
fun LauncherBottomBar(
    pinned: List<DiscoveredApp>,
    selectedId: String?,
    onHome: () -> Unit,
    onPin: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LauncherBottomBar(
        state = CarRailState(pinned = pinned, selectedId = selectedId),
        callbacks = CarRailCallbacks(onToggleHome = onHome, onPin = onPin),
        modifier = modifier,
    )
}

@Composable
private fun HorizontalRailLayout(
    state: CarRailState,
    callbacks: CarRailCallbacks,
    visibleDock: List<DiscoveredApp>,
    status: com.vayunmathur.auto.platform.PhoneStatus?,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = CarGutterPadding, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LauncherToggleButton(
            inAppLauncher = state.inAppLauncher,
            onClick = callbacks.onToggleHome,
        )
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (app in visibleDock) {
                DockCell(
                    app = app,
                    selected = app.id == state.selectedId,
                    onClick = { callbacks.onPin(app.id) },
                )
            }
            val widget = state.ongoingWidget
            if (widget != null) {
                CarRailWidget(
                    model = widget,
                    callbacks = callbacks.widgetCallbacks,
                )
            }
        }
        CarRailStatusCluster(
            status = status,
            unreadCount = state.unreadMessageCount,
            vertical = false,
            onClick = callbacks.onStatusClick,
        )
    }
}

@Composable
private fun VerticalRailLayout(
    state: CarRailState,
    callbacks: CarRailCallbacks,
    visibleDock: List<DiscoveredApp>,
    status: com.vayunmathur.auto.platform.PhoneStatus?,
) {
    Column(
        modifier = Modifier.fillMaxHeight().padding(horizontal = 6.dp, vertical = CarGutterPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        CarRailStatusCluster(
            status = status,
            unreadCount = state.unreadMessageCount,
            vertical = true,
            onClick = callbacks.onStatusClick,
            modifier = Modifier.fillMaxWidth(),
        )
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        ) {
            for (app in visibleDock) {
                DockCell(
                    app = app,
                    selected = app.id == state.selectedId,
                    onClick = { callbacks.onPin(app.id) },
                )
            }
            val widget = state.ongoingWidget
            if (widget != null) {
                VerticalOngoingShortcut(
                    model = widget,
                    callbacks = callbacks.widgetCallbacks,
                )
            }
        }
        LauncherToggleButton(
            inAppLauncher = state.inAppLauncher,
            onClick = callbacks.onToggleHome,
        )
    }
}

@Composable
private fun LauncherToggleButton(
    inAppLauncher: Boolean,
    onClick: () -> Unit,
) {
    val palette = CoolwalkDarkPalette
    val description =
        stringResource(if (inAppLauncher) R.string.car_dock_home else R.string.car_dock_apps)
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Color.Transparent,
        modifier =
            Modifier
                .size(RAIL_TOUCH_TARGET)
                .semantics {
                    contentDescription = description
                    role = Role.Button
                    selected = inAppLauncher
                },
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (inAppLauncher) {
                IconDashboard(
                    modifier = Modifier.size(30.dp).clearAndSetSemantics {},
                    tint = palette.primaryText,
                )
            } else {
                IconApps(
                    modifier = Modifier.size(30.dp).clearAndSetSemantics {},
                    tint = palette.primaryText,
                )
            }
        }
    }
}

/** One hotseat dock cell: circular app artwork on the dark rail with a crisp ring only when selected. */
@Composable
private fun DockCell(
    app: DiscoveredApp,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = CoolwalkDarkPalette
    val appLabel = app.label.toString()
    Surface(
        onClick = onClick,
        modifier =
            Modifier
                .size(RAIL_TOUCH_TARGET)
                .semantics {
                    contentDescription = appLabel
                    role = Role.Tab
                    this.selected = selected
                },
        color = if (selected) palette.dockHighlight else Color.Transparent,
        shape = CircleShape,
        border = if (selected) BorderStroke(2.dp, palette.dockActiveRing) else null,
    ) {
        Box(contentAlignment = Alignment.Center) {
            CarAppIcon(
                icon = app.icon,
                label = appLabel,
                contentDescription = null,
                size = DOCK_ICON_SIZE,
            )
        }
    }
}

@Composable
private fun VerticalOngoingShortcut(
    model: CarRailWidgetModel,
    callbacks: CarRailWidgetCallbacks,
) {
    val palette = CoolwalkDarkPalette
    val isCall = model is CarRailWidgetModel.Call
    val description =
        when (model) {
            is CarRailWidgetModel.Call ->
                model.info.number?.takeIf { it.isNotBlank() } ?: stringResource(R.string.car_call_unknown)
            is CarRailWidgetModel.Media ->
                model.info.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.car_media_nothing_playing)
        }
    Surface(
        onClick = if (isCall) callbacks.onOpenCall else callbacks.onOpenMedia,
        shape = CircleShape,
        color = if (isCall) palette.callAnswer else palette.cardSurfaceElevated,
        modifier =
            Modifier
                .size(52.dp)
                .semantics {
                    contentDescription = description
                    role = Role.Button
                },
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (isCall) {
                IconCall(modifier = Modifier.size(24.dp), tint = palette.onCallAction)
            } else {
                IconMusicNote(modifier = Modifier.size(24.dp), tint = palette.accent)
            }
        }
    }
}

private fun computeVisibleDock(
    pinned: List<DiscoveredApp>,
    selectedId: String?,
): List<DiscoveredApp> {
    val baseDock = pinned.take(MAX_DOCK_APPS)
    return if (selectedId != null && baseDock.none { it.id == selectedId }) {
        val transient = pinned.firstOrNull { it.id == selectedId }
        if (transient != null) baseDock + transient else baseDock
    } else {
        baseDock
    }
}

private const val MAX_DOCK_APPS = 4
private val RAIL_TOUCH_TARGET = 58.dp
private val DOCK_ICON_SIZE = 48.dp
