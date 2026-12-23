package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.PhoneStatus
import com.vayunmathur.library.ui.IconBatteryCharging
import com.vayunmathur.library.ui.IconBatteryFull
import com.vayunmathur.library.ui.IconBatteryLow
import com.vayunmathur.library.ui.IconDoNotDisturb
import com.vayunmathur.library.ui.IconNotifications
import com.vayunmathur.library.ui.IconSignalFull
import com.vayunmathur.library.ui.IconSignalNone
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberClock
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.time.Duration.Companion.seconds
import android.text.format.DateFormat as AndroidDateFormat

/**
 * Clickable Coolwalk rail status bar pill (`rail_statusbar.xml` /
 * `hero_vertical_rail_statusbar.xml`): compact pill on the `#000000` rail
 * (highlighted `#282A2C` when Notification Center is open, matching `10_notifications.png`)
 * showing notification bell/DND/unread badge, signal & battery icons, and crisp clock.
 */
@Composable
fun CarRailStatusCluster(
    status: PhoneStatus?,
    unreadCount: Int,
    vertical: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
) {
    val palette = CoolwalkDarkPalette
    val statusDescription = stringResource(R.string.car_dock_status)
    val badgeCount = maxOf(status?.notificationCount ?: 0, unreadCount)
    val clockText = rememberClockText()
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(CarStatusBarCornerRadius),
        color = if (selected) palette.dockHighlight else palette.backdrop,
        modifier =
            modifier
                .defaultMinSize(minWidth = 56.dp, minHeight = 56.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription = statusDescription
                    role = Role.Button
                    this.selected = selected
                },
    ) {
        if (vertical) {
            VerticalStatusBody(
                status = status,
                badgeCount = badgeCount,
                clockText = clockText,
            )
        } else {
            HorizontalStatusBody(
                status = status,
                badgeCount = badgeCount,
                clockText = clockText,
            )
        }
    }
}

@Composable
private fun HorizontalStatusBody(
    status: PhoneStatus?,
    badgeCount: Int,
    clockText: String,
) {
    val palette = CoolwalkDarkPalette
    Row(
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NotificationOrDndIndicator(
            badgeCount = badgeCount,
            doNotDisturb = status?.doNotDisturb == true,
        )
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        ) {
            val hasTopIcons = status?.signalBars != null || status?.batteryPercent != null
            if (hasTopIcons) {
                SignalBatteryRow(status = status)
            }
            Text(
                text = clockText,
                fontSize = 20.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Medium,
                color = palette.primaryText,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun VerticalStatusBody(
    status: PhoneStatus?,
    badgeCount: Int,
    clockText: String,
) {
    val palette = CoolwalkDarkPalette
    Column(
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        NotificationOrDndIndicator(
            badgeCount = badgeCount,
            doNotDisturb = status?.doNotDisturb == true,
        )
        val hasIcons = status?.signalBars != null || status?.batteryPercent != null
        if (hasIcons) {
            SignalBatteryRow(status = status)
        }
        Text(
            text = clockText,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = palette.primaryText,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun NotificationOrDndIndicator(
    badgeCount: Int,
    doNotDisturb: Boolean,
) {
    val palette = CoolwalkDarkPalette
    when {
        badgeCount > 0 -> {
            Surface(
                shape = CircleShape,
                color = palette.badgeBackground,
                modifier = Modifier.size(24.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = badgeCount.coerceAtMost(99).toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = palette.onBadge,
                        maxLines = 1,
                    )
                }
            }
        }
        doNotDisturb -> {
            IconDoNotDisturb(
                modifier = Modifier.size(20.dp),
                tint = palette.primaryText,
            )
        }
        else -> {
            IconNotifications(
                modifier = Modifier.size(20.dp),
                tint = palette.primaryText,
                contentDescription = null,
            )
        }
    }
}

@Composable
private fun SignalBatteryRow(status: PhoneStatus?) {
    val palette = CoolwalkDarkPalette
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val bars = status?.signalBars
        if (bars != null) {
            if (bars > 0) {
                IconSignalFull(Modifier.size(STATUS_ICON_SIZE), tint = palette.primaryText)
            } else {
                IconSignalNone(Modifier.size(STATUS_ICON_SIZE), tint = palette.secondaryText)
            }
        }
        val battery = status?.batteryPercent
        val charging = status?.batteryCharging == true
        if (battery != null) {
            when {
                charging -> IconBatteryCharging(Modifier.size(STATUS_ICON_SIZE), tint = palette.primaryText)
                battery <= LOW_BATTERY_PERCENT ->
                    IconBatteryLow(
                        Modifier.size(STATUS_ICON_SIZE),
                        tint = palette.callEnd,
                    )
                else -> IconBatteryFull(Modifier.size(STATUS_ICON_SIZE), tint = palette.primaryText)
            }
        }
    }
}

@Composable
private fun rememberClockText(): String {
    val context = LocalContext.current
    val locale = LocalLocale.current.platformLocale
    val now = rememberClock(1.seconds)
    val millis = now()
    val pattern = if (AndroidDateFormat.is24HourFormat(context)) "HH:mm" else "h:mm"
    return SimpleDateFormat(pattern, locale).format(Date(millis))
}

private val STATUS_ICON_SIZE = 16.dp
private const val LOW_BATTERY_PERCENT = 20
