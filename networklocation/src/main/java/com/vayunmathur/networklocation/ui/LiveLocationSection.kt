package com.vayunmathur.networklocation.ui

import android.content.Context
import android.location.Address
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.networklocation.R
import com.vayunmathur.networklocation.platform.hasFineLocation
import com.vayunmathur.networklocation.platform.locationUpdates
import com.vayunmathur.networklocation.platform.reverseGeocode
import kotlinx.coroutines.delay
import java.util.Locale

/** Re-geocode only after the GPS fix has moved this far, not on every one-second fix. */
private const val REGEOCODE_DISTANCE_M = 25f
private const val NANOS_PER_SECOND = 1_000_000_000L
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3_600L
private const val TICK_MS = 1_000L

private sealed interface GeocodeState {
    data object WaitingForGps : GeocodeState

    data object Looking : GeocodeState

    data class Found(
        val address: Address,
        val from: Location,
    ) : GeocodeState

    data object NoMatch : GeocodeState

    data class Failed(
        val message: String,
    ) : GeocodeState
}

/**
 * Live check of both halves of the app: the GPS fix, this app's own network-location fix, and
 * the GPS fix run through the offline geocoder. GPS rather than the network fix is geocoded so
 * the geocoder is judged against a position that does not depend on the beacon stores.
 */
@Composable
fun LiveLocationSection(
    modifier: Modifier = Modifier,
    // Injectable so tests can drive the Found/Failed states without a geocoder backend;
    // production always uses the system Geocoder through this app's own GeocodeService.
    geocodeLookup: suspend (Context, Double, Double) -> Result<Address?> =
        { context, lat, lon -> reverseGeocode(context, lat, lon) },
) {
    val context = LocalContext.current
    var hasPermission by remember(context) { mutableStateOf(hasFineLocation(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    if (!LocalInspectionMode.current) {
        DisposableEffect(lifecycleOwner, context) {
            val observer =
                LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        hasPermission = hasFineLocation(context)
                    }
                }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
    }

    if (!hasPermission) {
        Column(modifier) {
            LiveCheckHeading()
            Text(
                stringResource(R.string.location_permission_needed),
                modifier =
                    Modifier
                        .padding(top = Spacing.xs)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    val gpsFlow = remember(context) { locationUpdates(context, LocationManager.GPS_PROVIDER) }
    val networkFlow = remember(context) { locationUpdates(context, LocationManager.NETWORK_PROVIDER) }
    val gps by gpsFlow.collectAsStateWithLifecycle(initialValue = null)
    val network by networkFlow.collectAsStateWithLifecycle(initialValue = null)

    // Fix ages are shown live while started; pause ticking when backgrounded.
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtimeNanos()) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            now = SystemClock.elapsedRealtimeNanos()
            while (true) {
                delay(TICK_MS)
                now = SystemClock.elapsedRealtimeNanos()
            }
        }
    }

    var anchor by remember { mutableStateOf<Location?>(null) }
    LaunchedEffect(gps) {
        val fix = gps ?: return@LaunchedEffect
        if (anchor?.let { it.distanceTo(fix) > REGEOCODE_DISTANCE_M } != false) anchor = fix
    }
    var geocode by remember { mutableStateOf<GeocodeState>(GeocodeState.WaitingForGps) }
    LaunchedEffect(anchor) {
        val fix = anchor ?: return@LaunchedEffect
        geocode = GeocodeState.Looking
        geocode =
            geocodeLookup(context, fix.latitude, fix.longitude).fold(
                onSuccess = { a -> a?.let { GeocodeState.Found(it, fix) } ?: GeocodeState.NoMatch },
                onFailure = { error ->
                    val reason = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
                    GeocodeState.Failed(reason)
                },
            )
    }

    Column(modifier) {
        LiveCheckHeading()
        FixCard(
            title = stringResource(R.string.provider_gps),
            fix = gps,
            now = now,
            emptyText = stringResource(R.string.waiting_for_gps),
        )
        FixCard(
            title = stringResource(R.string.provider_network),
            fix = network,
            now = now,
            emptyText = stringResource(R.string.waiting_for_network),
            comparedTo = gps,
        )
        GeocodeCard(geocode)
    }
}

@Composable
private fun LiveCheckHeading() {
    Text(
        stringResource(R.string.live_check_title),
        modifier = Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun FixCard(
    title: String,
    fix: Location?,
    now: Long,
    emptyText: String,
    comparedTo: Location? = null,
) {
    Card(
        Modifier
            .fillMaxWidth()
            .padding(top = Spacing.md)
            .semantics(mergeDescendants = true) {},
    ) {
        Column(Modifier.padding(Spacing.lg)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (fix == null) {
                Text(
                    emptyText,
                    Modifier.padding(top = Spacing.xs),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }
            Text(
                coords(fix.latitude, fix.longitude),
                Modifier.padding(top = Spacing.xs),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val ageSeconds = (now - fix.elapsedRealtimeNanos).coerceAtLeast(0) / NANOS_PER_SECOND
            val details =
                buildList {
                    if (fix.hasAccuracy()) add(stringResource(R.string.fix_accuracy, fix.accuracy))
                    add(formatAge(ageSeconds))
                    comparedTo?.let { add(stringResource(R.string.distance_from_gps, it.distanceTo(fix))) }
                }
            Text(
                details.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun formatAge(seconds: Long): String =
    when {
        seconds < SECONDS_PER_MINUTE -> stringResource(R.string.fix_age_seconds, seconds)
        seconds < SECONDS_PER_HOUR -> stringResource(R.string.fix_age_minutes, seconds / SECONDS_PER_MINUTE)
        else -> stringResource(R.string.fix_age_hours, seconds / SECONDS_PER_HOUR)
    }

@Composable
private fun GeocodeCard(state: GeocodeState) {
    Card(
        Modifier
            .fillMaxWidth()
            .padding(top = Spacing.md)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(Spacing.lg)) {
            Text(
                stringResource(R.string.provider_geocoder),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val body = Modifier.padding(top = Spacing.xs)
            when (state) {
                GeocodeState.WaitingForGps ->
                    Text(
                        stringResource(R.string.geocoder_waiting),
                        body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                GeocodeState.Looking ->
                    Text(
                        stringResource(R.string.geocoder_looking),
                        body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                GeocodeState.NoMatch ->
                    Text(
                        stringResource(R.string.geocoder_no_match),
                        body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                is GeocodeState.Failed ->
                    Text(
                        stringResource(R.string.geocoder_failed, state.message),
                        body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                is GeocodeState.Found -> FoundAddress(state.address, state.from)
            }
        }
    }
}

@Composable
private fun FoundAddress(
    a: Address,
    from: Location,
) {
    Text(
        a.getAddressLine(0) ?: a.featureName ?: stringResource(R.string.unnamed_place),
        Modifier.padding(top = Spacing.xs),
        style = MaterialTheme.typography.bodyLarge,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    val parts = listOfNotNull(a.thoroughfare, a.locality, a.adminArea, a.postalCode, a.countryCode)
    if (parts.isNotEmpty()) {
        Text(
            parts.joinToString(", "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (a.hasLatitude() && a.hasLongitude()) {
        val match = FloatArray(1)
        Location.distanceBetween(from.latitude, from.longitude, a.latitude, a.longitude, match)
        Text(
            stringResource(R.string.geocoder_record_detail, coords(a.latitude, a.longitude), match[0]),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun coords(
    lat: Double,
    lon: Double,
) = "%.6f, %.6f".format(Locale.US, lat, lon)
