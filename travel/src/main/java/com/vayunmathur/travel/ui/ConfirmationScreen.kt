package com.vayunmathur.travel.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.ElevatedCard
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconCheckCircle
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.travel.R
import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.data.TRIP_STATUS_FAILED
import com.vayunmathur.travel.data.TRIP_STATUS_PARTIAL
import com.vayunmathur.travel.data.TRIP_STATUS_PENDING_PAYMENT
import com.vayunmathur.travel.data.TRIP_STATUS_PROCESSING
import com.vayunmathur.travel.domain.isCheckoutUnexpired
import com.vayunmathur.travel.domain.isTripAwaitingPayment
import com.vayunmathur.travel.domain.isTripPollingStatus
import com.vayunmathur.travel.domain.tripStatusLabel
import com.vayunmathur.travel.platform.CheckoutState
import com.vayunmathur.travel.platform.ConfirmationActions
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.TripPollState

/**
 * Stateless post-payment confirmation: the booked trip's final status with
 * its booking reference, plus complete-payment/refresh actions while the
 * payment is still pending. Rendered from literals by previews.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmationScreen(
    trip: BookedTrip?,
    poll: TripPollState,
    checkout: CheckoutState,
    paying: Boolean,
    actions: ConfirmationActions,
) {
    DetailScaffold(
        title = stringResource(confirmationTitle(trip?.status.orEmpty())),
    ) {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (trip == null) {
                Text(stringResource(R.string.trip_not_found), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { actions.backToSearch() }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.back_to_search))
                }
                return@Column
            }

            IconCheckCircle(
                modifier = Modifier.size(64.dp).padding(top = 8.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                stringResource(confirmationHeadline(trip.status)),
                style = MaterialTheme.typography.headlineSmall
            )

            if (poll is TripPollState.Polling || trip.status == TRIP_STATUS_PROCESSING) {
                Text(
                    stringResource(R.string.confirming_payment),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }

            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ConfirmationDetailRow(
                        stringResource(R.string.booking_reference),
                        trip.bookingReference.ifBlank { "—" },
                        emphasize = true
                    )
                    HorizontalDivider()
                    ConfirmationDetailRow(stringResource(R.string.route_label), trip.route)
                    ConfirmationDetailRow(stringResource(R.string.departs), TravelViewModel.prettyDate(trip.departDate))
                    ConfirmationDetailRow(
                        stringResource(if (isTripAwaitingPayment(trip.status)) R.string.amount_due else R.string.amount_paid),
                        formatMoney(trip.amount, trip.currency)
                    )
                    ConfirmationDetailRow(stringResource(R.string.status_label), stringResource(tripStatusLabel(trip.status)))
                    if (trip.status == TRIP_STATUS_FAILED && trip.failureMessage.isNotBlank()) {
                        Text(
                            trip.failureMessage,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            if (isTripAwaitingPayment(trip.status)) {
                (poll as? TripPollState.Error)?.let {
                    Text(
                        it.message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                (checkout as? CheckoutState.Error)?.let {
                    Text(
                        it.message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (isCheckoutUnexpired(trip.checkoutExpiresAt)) {
                    val loading = checkout is CheckoutState.Loading
                    Button(
                        onClick = { actions.completePayment() },
                        enabled = !loading && !paying,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.complete_payment)) }
                } else {
                    Text(
                        stringResource(R.string.payment_link_expired),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            if (isTripPollingStatus(trip.status) || trip.status == TRIP_STATUS_PARTIAL) {
                OutlinedButton(
                    onClick = { actions.refreshStatus() },
                    enabled = poll !is TripPollState.Polling,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.refresh_status)) }
            }

            if (com.vayunmathur.travel.domain.Pkpass.isEligible(trip)) {
                OutlinedButton(
                    onClick = { actions.addToWallet() },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.add_to_wallet)) }
            }

            Button(onClick = { actions.done() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(UiR.string.done))
            }
            OutlinedButton(
                onClick = { actions.viewItinerary() },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.view_full_itinerary)) }
            OutlinedButton(
                onClick = { actions.viewTrips() },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.view_my_trips)) }
        }
    }
}

private fun confirmationTitle(status: String): Int = when (status) {
    TRIP_STATUS_PENDING_PAYMENT -> R.string.status_payment_pending
    TRIP_STATUS_PROCESSING -> R.string.status_processing
    TRIP_STATUS_PARTIAL -> R.string.status_partial
    TRIP_STATUS_FAILED -> R.string.status_failed
    else -> R.string.booking_confirmed
}

private fun confirmationHeadline(status: String): Int = when (status) {
    TRIP_STATUS_PENDING_PAYMENT -> R.string.payment_pending_headline
    TRIP_STATUS_PROCESSING -> R.string.confirming_payment
    TRIP_STATUS_PARTIAL -> R.string.partial_headline
    TRIP_STATUS_FAILED -> R.string.booking_failed_headline
    else -> R.string.you_re_booked
}

@Composable
private fun ConfirmationDetailRow(label: String, value: String, emphasize: Boolean = false) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = if (emphasize) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
            color = if (emphasize) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            fontWeight = if (emphasize) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}
