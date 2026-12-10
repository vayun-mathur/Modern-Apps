package com.vayunmathur.taxi.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconNavigationArrow
import com.vayunmathur.taxi.R
import com.vayunmathur.taxi.data.RideStatusResult
import com.vayunmathur.taxi.network.lyft.LyftProvider
import kotlinx.coroutines.launch

/**
 * The "Current ride" tab. Checks for an in-progress ride on entry and pull-to-refresh; if there
 * is one, shows live tracking, otherwise a simple "no ride" message. Deliberately minimal state —
 * no cross-tab navigation or ride mutations happen here beyond the explicit Cancel button inside
 * tracking.
 */
@Composable
fun CurrentRideScreen(onCancelRideRequest: (String) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rideId by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }

    suspend fun refreshActiveRide() {
        loading = true
        val lyft = LyftProvider(context.applicationContext)
        rideId = if (lyft.isSignedIn()) {
            (lyft.activeRide() as? RideStatusResult.Active)?.ride?.rideId
        } else {
            null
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

    AppScaffold(
        title = stringResource(R.string.nav_current_ride),
        isRefreshing = loading,
        onRefresh = { scope.launch { refreshActiveRide() } },
    ) { padding ->
        if (!loading) {
            EmptyState(
                title = stringResource(R.string.no_current_ride),
                modifier = Modifier.fillMaxSize().padding(padding),
                icon = { IconNavigationArrow(Modifier.size(48.dp)) },
            )
        }
    }
}
