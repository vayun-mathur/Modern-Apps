package com.vayunmathur.findfamily.ui

import android.content.Context
import android.location.Geocoder
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.data.Coord
import com.vayunmathur.findfamily.data.Waypoint
import com.vayunmathur.findfamily.data.havershine
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.formatSpeed
import com.vayunmathur.library.wearlink.findfamily.WearWatchLocation
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * The owner's paired watch card, visually matching [UserCard]: circular avatar
 * ([WatchPicture]), name ("Your watch"), last-updated status + optional place,
 * travelling speed, and battery bar icon. Tapping opens `Route.WatchSheet`
 * where Find and Ring actions live (display-only when [onClick] is null).
 */
@Composable
fun WatchDeviceCard(
    watchLocation: WearWatchLocation?,
    placeName: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val watchTitle = stringResource(R.string.your_watch)
    val viewDetailsLabel = stringResource(R.string.view_person_details_content_description, watchTitle)
    val cardModifier = if (onClick != null) {
        Modifier
            .semantics(mergeDescendants = true) {}
            .clickable(onClickLabel = viewDetailsLabel, role = Role.Button, onClick = onClick)
    } else {
        Modifier.semantics(mergeDescendants = true) {}
    }
    Card(cardModifier) {
        ListItem(
            leadingContent = { WatchPicture(40.dp) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            content = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        watchTitle,
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            },
            supportingContent = {
                if (watchLocation == null) {
                    Text(stringResource(R.string.watch_device_no_location))
                } else {
                    val lastUpdatedTime = if (watchLocation.updatedAtMillis > 0L) {
                        timestring(Instant.fromEpochMilliseconds(watchLocation.updatedAtMillis), context)
                    } else {
                        stringResource(R.string.auto_toggle_never)
                    }
                    val trimmedPlace = placeName?.trim()?.takeIf { it.isNotEmpty() }
                    Text(
                        if (trimmedPlace != null) {
                            stringResource(R.string.watch_card_status_at_place, lastUpdatedTime, trimmedPlace)
                        } else {
                            stringResource(R.string.watch_card_status, lastUpdatedTime)
                        },
                    )
                }
            },
            trailingContent = {
                if (watchLocation != null) {
                    val speed = watchLocation.speedMps.takeIf { it.isFinite() && it >= 0f } ?: 0f
                    Column(horizontalAlignment = Alignment.End) {
                        Text(speed.formatSpeed(), style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.height(2.dp))
                        if (watchLocation.batteryPercent in 0..100) {
                            BatteryBar(watchLocation.batteryPercent.toFloat())
                        }
                    }
                }
            },
        )
    }
}

/** Matches [watchLocation] against saved places (waypoints), returning the containing place name if any. */
internal fun resolveWatchWaypointName(
    watchLocation: WearWatchLocation?,
    waypoints: List<Waypoint>,
): String? {
    val watch = watchLocation ?: return null
    val coord = Coord(watch.latE7 / 1e7, watch.lonE7 / 1e7)
    return waypoints.firstOrNull { wp ->
        wp.range.isFinite() && wp.range > 0.0 && havershine(wp.coord, coord) <= wp.range
    }?.name
}

/** Best-effort reverse geocode for a watch coordinate when it is not inside any saved place. */
@Suppress("TooGenericExceptionCaught")
internal suspend fun reverseGeocodeWatchPlace(
    context: Context,
    watchLocation: WearWatchLocation,
): String? = withContext(Dispatchers.IO) {
    if (!Geocoder.isPresent()) return@withContext null
    runCatching {
        val geocoder = Geocoder(context, Locale.getDefault())
        suspendCancellableCoroutine<String?> { cont ->
            try {
                geocoder.getFromLocation(
                    watchLocation.latE7 / 1e7,
                    watchLocation.lonE7 / 1e7,
                    1,
                ) { addresses ->
                    val addr = addresses.firstOrNull()
                    val label = addr?.featureName ?: addr?.thoroughfare ?: addr?.locality
                    if (cont.isActive) cont.resume(label)
                }
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }.getOrNull()
}
