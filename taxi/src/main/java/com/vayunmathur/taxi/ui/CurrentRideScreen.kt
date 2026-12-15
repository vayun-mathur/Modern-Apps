package com.vayunmathur.taxi.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconNavigationArrow
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.taxi.R
import com.vayunmathur.taxi.data.RideStatusResult
import com.vayunmathur.taxi.network.lyft.LyftProvider
import kotlinx.coroutines.launch

/**
 * The "Current ride" tab. Checks for an in-progress ride on entry and pull-to-refresh; if there
 * is one, shows live tracking, otherwise a simple "no ride" message (or an error card if the
 * check failed). Deliberately minimal state — no cross-tab navigation or ride mutations happen
 * here beyond the explicit Cancel button inside tracking.
 */
@Composable
fun CurrentRideScreen(onCancelRideRequest: (String) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rideId by rememberSaveable { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }

    suspend fun refreshActiveRide() {
        loading = true
        error = null
        val lyft = LyftProvider(context.applicationContext)
        if (!lyft.isSignedIn()) {
            rideId = null
        } else {
            when (val result = lyft.activeRide()) {
                is RideStatusResult.Active -> rideId = result.ride.rideId
                is RideStatusResult.Failed -> {
                    rideId = null
                    error = result.message
                }
                RideStatusResult.None,
                RideStatusResult.Unsupported,
                -> rideId = null
            }
        }
        loading = false
    }

    LaunchedEffect(Unit) {
        refreshActiveRide()
    }

    val id = rideId
    if (id != null) {
        RideTrackingScreen(rideId = id, onCancelRideRequest = onCancelRideRequest)
        return
    }

    CurrentRideContent(
        loading = loading,
        error = error,
        onRefresh = { scope.launch { refreshActiveRide() } },
    )
}

@Composable
internal fun CurrentRideContent(
    loading: Boolean,
    error: String?,
    onRefresh: () -> Unit,
) {
    AppScaffold(
        title = stringResource(R.string.nav_current_ride),
        isRefreshing = loading,
        onRefresh = onRefresh,
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            if (!loading) {
                val currentError = error
                if (currentError != null) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(16.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Card(
                            Modifier
                                .fillMaxWidth()
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, top = 8.dp, end = 6.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    stringResource(R.string.tracking_error, currentError),
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                TextButton(onClick = onRefresh) {
                                    Text(stringResource(R.string.retry), maxLines = 1)
                                }
                            }
                        }
                    }
                } else {
                    EmptyState(
                        title = stringResource(R.string.no_current_ride),
                        modifier = Modifier.fillMaxSize(),
                        icon = { IconNavigationArrow(Modifier.size(48.dp)) },
                    )
                }
            }
        }
    }
}
