package com.vayunmathur.travel.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.AssistChip
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ElevatedCard
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconFlight
import com.vayunmathur.library.ui.IconHotel
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.travel.R
import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.data.TRIP_STATUS_CANCELLED
import com.vayunmathur.travel.domain.isTripPollingStatus
import com.vayunmathur.travel.domain.tripStatusLabel
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.TripsActions

/**
 * Stateless trips hub: every stored trip (flights + stays), rendered from
 * literals by previews. Pull-to-refresh (or the top action) refreshes
 * pending trips; each row also carries its own refresh while pending.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripsScreen(
    trips: List<BookedTrip>,
    hasLoaded: Boolean,
    actions: TripsActions,
) {
    val pending = trips.any { isTripPollingStatus(it.status) }
    AppScaffold(
        title = stringResource(R.string.my_trips),
        onNavigateBack = { actions.back() },
        isRefreshing = !hasLoaded || pending,
        onRefresh = { trips.forEach { actions.refreshTrip(it) } },
        actions = {
            IconButton(onClick = { trips.forEach { actions.refreshTrip(it) } }) {
                IconRefresh()
            }
        },
    ) { padding ->
        if (!hasLoaded && trips.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding))
            return@AppScaffold
        }
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                if (trips.isNotEmpty()) {
                    items(trips) { trip ->
                        LocalTripCard(
                            trip = trip,
                            onClick = { actions.openTrip(trip) },
                            onRefresh = { actions.refreshTrip(trip) },
                        )
                    }
                } else {
                    item {
                        StatusBox(
                            loading = false,
                            error = null,
                            isEmpty = true,
                            emptyMessage = stringResource(R.string.no_booked_trips),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalTripCard(
    trip: BookedTrip,
    onClick: () -> Unit,
    onRefresh: () -> Unit,
) {
    val refreshDesc = stringResource(R.string.refresh_trip_desc, trip.route)
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (trip.type == "stay") {
                IconHotel()
            } else {
                IconFlight()
            }
            Column(Modifier.weight(1f)) {
                Text(
                    trip.route,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${TravelViewModel.prettyDate(trip.departDate)} · ${trip.bookingReference.ifBlank { stringResource(tripStatusLabel(trip.status)) }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isTripPollingStatus(trip.status)) {
                    AssistChip(onClick = onClick, label = { Text(stringResource(R.string.payment_due)) })
                } else if (trip.status.equals(TRIP_STATUS_CANCELLED, ignoreCase = true)) {
                    AssistChip(onClick = onClick, label = { Text(stringResource(R.string.cancelled)) })
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    formatMoney(trip.amount, trip.currency),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (isTripPollingStatus(trip.status)) {
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.semantics { contentDescription = refreshDesc },
                    ) { IconRefresh() }
                }
            }
        }
    }
}
