package com.vayunmathur.taxi.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.ResultEffect
import com.vayunmathur.taxi.R
import com.vayunmathur.taxi.data.ActiveRide
import com.vayunmathur.taxi.data.DriverLocation
import com.vayunmathur.taxi.data.RideStatusResult
import com.vayunmathur.taxi.network.lyft.LyftProvider
import com.vayunmathur.taxi.notifications.RideTrackingService
import kotlinx.coroutines.delay

/**
 * Live tracking for one ride: the driver's position against the pickup and destination, the
 * current status, an ETA, and the driver/vehicle details — laid out as a full-bleed map with a
 * rounded card floating over the bottom (mirrors fooddelivery's OrderTrackingScreen).
 *
 * Polls the active ride (~5s) for status/ETA and the driver location (~3s) for smoother marker
 * movement, stopping once the ride is terminal. No navigation action cancels or ends the ride —
 * only the explicit Cancel button does.
 */
@Composable
fun RideTrackingScreen(
    rideId: String,
    onCancelRideRequest: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val provider = remember { LyftProvider(context.applicationContext) }

    var ride by remember { mutableStateOf<ActiveRide?>(null) }
    var liveLocation by remember { mutableStateOf<DriverLocation?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var ended by rememberSaveable(rideId) { mutableStateOf(false) }
    var cancelling by remember { mutableStateOf(false) }
    // Cancel confirmation and its result are dialog routes
    // (Route.CancelRideDialog / Route.CancelResultDialog); the cancel
    // attempt reports back here so a confirmed cancel ends tracking.
    ResultEffect<String>(RESULT_RIDE_CANCEL_ATTEMPT) { encoded ->
        val outcome = encoded.substringBefore(':')
        cancelling = outcome == "started"
        // A failed cancel leaves the ride live: only a confirmed
        // cancel ends tracking, so the user can retry after a
        // transient failure instead of being stranded on a
        // screen that claims the ride ended.
        if (outcome == "done") ended = true
    }

    fun isDone() = ended || ride?.status?.isTerminal == true

    // Active-ride poll: status, driver/vehicle details, per-stop ETA.
    LaunchedEffect(rideId) {
        // Keep the background Live Update tracker running for this ride too, so tracking
        // opened from the Current ride tab (or a re-opened app) is covered. Idempotent.
        RideTrackingService.start(context, rideId)
        while (true) {
            when (val result = provider.activeRide()) {
                is RideStatusResult.Active -> {
                    ride = result.ride
                    error = null
                }
                RideStatusResult.None -> {
                    // The active-ride endpoint may not surface a just-booked ride; fall back to
                    // reading it directly by id before giving up.
                    when (val byId = provider.rideById(rideId)) {
                        is RideStatusResult.Active -> {
                            ride = byId.ride
                            error = null
                        }
                        // A transient lookup failure must not end tracking for a
                        // live ride: surface it and keep polling, mirroring the
                        // active-ride Failed branch above.
                        is RideStatusResult.Failed -> error = byId.message
                        else -> ended = true
                    }
                }
                is RideStatusResult.Failed -> error = result.message
                RideStatusResult.Unsupported -> ended = true
            }
            if (isDone()) break
            delay(5_000)
        }
    }

    // Higher-frequency driver-location poll for smoother marker movement.
    LaunchedEffect(rideId) {
        while (true) {
            if (isDone()) break
            provider.driverLocation(rideId)?.let { liveLocation = it }
            delay(3_000)
        }
    }

    val driverLoc = liveLocation ?: ride?.driverLocation
    val done = isDone()

    RideTrackingContent(
        ride = ride,
        driverLoc = driverLoc,
        error = error,
        ended = ended,
        done = done,
        cancelling = cancelling,
        onCall = { phone -> ExternalIntents.dial(context, phone) },
        onCancel = { onCancelRideRequest(rideId) },
    )
}

@Composable
internal fun RideTrackingContent(
    ride: ActiveRide?,
    driverLoc: DriverLocation?,
    error: String?,
    ended: Boolean,
    done: Boolean,
    cancelling: Boolean,
    onCall: (String) -> Unit,
    onCancel: () -> Unit,
) {
    AppScaffold(title = stringResource(R.string.tracking_title)) { padding ->
        if (isExpandedWidth()) {
            TaxiRideWideLayout(
                map = { mapModifier -> TrackingMap(ride, driverLoc, mapModifier) },
                panel = { panelModifier ->
                    Surface(
                        modifier = panelModifier,
                        tonalElevation = 2.dp,
                    ) {
                        RideTrackingStatusPanel(
                            ride = ride,
                            error = error,
                            ended = ended,
                            done = done,
                            cancelling = cancelling,
                            onCall = onCall,
                            onCancel = onCancel,
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                        )
                    }
                },
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        } else {
            Box(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
                TrackingMap(ride, driverLoc, Modifier.fillMaxSize())

                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                    tonalElevation = 3.dp,
                    shadowElevation = 12.dp,
                ) {
                    RideTrackingStatusPanel(
                        ride = ride,
                        error = error,
                        ended = ended,
                        done = done,
                        cancelling = cancelling,
                        onCall = onCall,
                        onCancel = onCancel,
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp)
                            .padding(bottom = padding.calculateBottomPadding()),
                    )
                }
            }
        }
    }
}

@Composable
private fun RideTrackingStatusPanel(
    ride: ActiveRide?,
    error: String?,
    ended: Boolean,
    done: Boolean,
    cancelling: Boolean,
    onCall: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            ride != null -> {
                StatusHeader(ride, ended)
                DriverCard(ride, onCall = onCall)
                if (!done) {
                    Button(
                        onClick = onCancel,
                        enabled = !cancelling,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            stringResource(
                                if (cancelling) R.string.cancelling else R.string.cancel_ride,
                            ),
                        )
                    }
                }
            }

            error != null ->
                Text(
                    stringResource(R.string.tracking_error, error),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )

            else ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.tracking_loading))
                }
        }
    }
}
