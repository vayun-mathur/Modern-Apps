package com.vayunmathur.launcher.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.IconWifiFull
import com.vayunmathur.library.ui.IconWifiOff
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.animatedFloat
import com.vayunmathur.library.ui.rememberClock
import com.vayunmathur.library.ui.rememberIs24Hour
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * The header: date over a quiet "Home" label on the left, clock and network
 * on the right. The clock is generous (display style) but no longer a
 * 13%-of-panel headline competing with the banners; Down from the network
 * chip lands on the first Apps row, Up from that row returns here.
 */
@Composable
fun TvClockHeader(
    onOpenNetworkSettings: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            val clock = rememberClock(1.seconds)
            Text(
                text = dateLabel(clock()),
                style = MaterialTheme.typography.titleMedium,
                color = Color(0xB8FFFFFF),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Home",
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                maxLines = 1,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            val clock = rememberClock(1.seconds)
            val is24Hour = rememberIs24Hour()
            Text(
                text = timeLabel(clock(), is24Hour),
                style = MaterialTheme.typography.displaySmall,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TvNetworkTile(onOpenNetworkSettings = onOpenNetworkSettings)
        }
    }
}

/** "Saturday, 17 October" shape: weekday + locale-ordered month/day. */
private fun dateLabel(nowMillis: Long): String {
    val date = Instant.fromEpochMilliseconds(nowMillis)
        .toLocalDateTime(TimeZone.currentSystemDefault()).date
    val weekday = DateString.dateWeekdayNoYear(date).substringBefore(',')
    val monthDay = DateString.dateMonthDay(date)
    return "$weekday, $monthDay"
}

private fun timeLabel(nowMillis: Long, is24Hour: Boolean): String {
    val time = Instant.fromEpochMilliseconds(nowMillis)
        .toLocalDateTime(TimeZone.currentSystemDefault()).time
    return DateString.timeNumeric(time, is24Hour)
}

/** Focusable network chip: icon plus Wi-Fi/Offline label, with the shared focus halo. */
@Composable
private fun TvNetworkTile(
    onOpenNetworkSettings: () -> Unit,
) {
    val online by rememberLauncherOnline()
    var focused by remember { mutableStateOf(false) }
    val scale = animatedFloat(if (focused) TvHomeDesign.FocusScale else 1f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(MaterialTheme.shapes.largeIncreased)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            // Constant geometry in both states (see TvActionsRow): the ring layers are
            // always present, transparent when unfocused, so focus never remeasures
            // this chip or shifts its content.
            .border(1.dp, Color(0x22FFFFFF), MaterialTheme.shapes.largeIncreased)
            .border(
                width = 3.dp,
                color = if (focused) Color.Black else Color.Transparent,
                shape = MaterialTheme.shapes.largeIncreased,
            )
            .padding(3.dp)
            .border(
                width = 3.dp,
                color = if (focused) Color.White else Color.Transparent,
                shape = MaterialTheme.shapes.largeIncreased,
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onOpenNetworkSettings)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        if (online) {
            IconWifiFull(modifier = Modifier.size(26.dp), tint = Color.White)
        } else {
            IconWifiOff(modifier = Modifier.size(26.dp), tint = Color(0xB8FFFFFF))
        }
        Text(
            text = if (online) "Wi-Fi" else "Offline",
            style = MaterialTheme.typography.titleSmall,
            color = Color.White,
            modifier = Modifier.padding(start = 8.dp),
            maxLines = 1,
        )
    }
}

/**
 * Launcher-local validated-internet signal for the TV network chip.
 *
 * Kept local so the launcher — which takes no `:library:network` dependency —
 * does not reintroduce the #884 permission leak. The required
 * `ACCESS_NETWORK_STATE` is declared by this app's own manifest.
 */
@Composable
private fun rememberLauncherOnline(): State<Boolean> {
    val context = LocalContext.current
    return produceState(initialValue = false, context) {
        val cm = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            value = false
            return@produceState
        }
        fun validated(): Boolean {
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
        value = validated()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { value = validated() }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                value = validated()
            }
            override fun onLost(network: Network) { value = validated() }
            override fun onUnavailable() { value = false }
        }
        runCatching { cm.registerDefaultNetworkCallback(callback) }
        awaitDispose { runCatching { cm.unregisterNetworkCallback(callback) } }
    }
}
