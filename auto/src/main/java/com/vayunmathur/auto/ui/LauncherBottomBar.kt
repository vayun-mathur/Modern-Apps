package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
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
import com.vayunmathur.auto.platform.PhoneStatus
import com.vayunmathur.library.ui.Badge
import com.vayunmathur.library.ui.BadgedBox
import com.vayunmathur.library.ui.IconBatteryCharging
import com.vayunmathur.library.ui.IconBatteryFull
import com.vayunmathur.library.ui.IconBatteryLow
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDoNotDisturb
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconSignalFull
import com.vayunmathur.library.ui.IconSignalNone
import com.vayunmathur.library.ui.LocalContentColor
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberClock
import java.text.DateFormat
import java.util.Date
import kotlin.time.Duration.Companion.seconds

/**
 * The car launcher's bottom bar: home | pins | status.
 *
 * Left: home returns to the grid. Center: pinned apps in stored order plus
 * the open app when it isn't pinned (transient trailing icon, gone on
 * home). Right: the status cluster (signal, battery, DND, badge, clock)
 * from the phone monitor's flow.
 */
@Composable
fun LauncherBottomBar(
    pinned: List<DiscoveredApp>,
    selectedId: String?,
    onHome: () -> Unit,
    onPin: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val status by CarLauncherState.phoneStatus.collectAsStateWithLifecycle()
    val homeDescription = stringResource(R.string.car_dock_home)
    Surface(
        modifier = modifier.fillMaxWidth(),
        tonalElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onHome,
                modifier =
                    Modifier.semantics {
                        contentDescription = homeDescription
                        selected = selectedId == null
                    },
            ) {
                IconHome(
                    modifier = Modifier.clearAndSetSemantics {},
                    tint = statusTint(selectedId == null),
                )
            }
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val baseDock = pinned.take(MAX_DOCK_APPS)
                val visibleDock =
                    if (selectedId != null && baseDock.none { it.id == selectedId }) {
                        val transient = pinned.firstOrNull { it.id == selectedId }
                        if (transient != null) baseDock + transient else baseDock
                    } else {
                        baseDock
                    }
                for (app in visibleDock) {
                    DockCell(
                        app = app,
                        selected = app.id == selectedId,
                        onClick = { onPin(app.id) },
                    )
                }
            }
            StatusCluster(status = status)
        }
    }
}

/** One dock cell: the app artwork, pill-highlighted while its app is open. */
@Composable
private fun DockCell(
    app: DiscoveredApp,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val appLabel = app.label.toString()
    Surface(
        onClick = onClick,
        modifier =
            Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics {
                    contentDescription = appLabel
                    role = Role.Tab
                    this.selected = selected
                },
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        shape = MaterialTheme.shapes.large,
    ) {
        CarAppIcon(
            icon = app.icon,
            label = appLabel,
            contentDescription = null,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun statusTint(selected: Boolean) =
    if (selected) MaterialTheme.colorScheme.primary else LocalContentColor.current

/**
 * Phone status for the driver: cell signal, battery, DND, message badge, and
 * the clock. Absent sources stay gone — nothing is faked.
 */
@Composable
private fun StatusCluster(
    status: PhoneStatus?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val bars = status?.signalBars
        if (bars != null) {
            if (bars > 0) {
                IconSignalFull(Modifier.size(20.dp))
            } else {
                IconSignalNone(Modifier.size(20.dp))
            }
        }
        val battery = status?.batteryPercent
        val charging = status?.batteryCharging == true
        if (battery != null) {
            when {
                charging -> IconBatteryCharging(Modifier.size(20.dp))
                battery <= LOW_BATTERY_PERCENT -> IconBatteryLow(Modifier.size(20.dp))
                else -> IconBatteryFull(Modifier.size(20.dp))
            }
            Text(
                text = "$battery%",
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                softWrap = false,
            )
        }
        if (status?.doNotDisturb == true) {
            IconDoNotDisturb(Modifier.size(20.dp))
        }
        val badge = status?.notificationCount ?: 0
        if (badge > 0) {
            BadgedBox(badge = { Badge { Text(badge.coerceAtMost(99).toString()) } }) {
                Spacer(Modifier.width(0.dp))
            }
        }
        Text(
            text = rememberClockText(),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun rememberClockText(): String {
    val now = rememberClock(1.seconds)
    val millis = now()
    return DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(millis))
}

private const val MAX_DOCK_APPS = 5
private const val LOW_BATTERY_PERCENT = 20
