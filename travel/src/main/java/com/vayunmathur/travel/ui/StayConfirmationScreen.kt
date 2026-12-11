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
import com.vayunmathur.travel.domain.isCheckoutUnexpired
import com.vayunmathur.travel.domain.isTripAwaitingPayment
import com.vayunmathur.travel.domain.isTripPollingStatus
import com.vayunmathur.travel.domain.tripStatusLabel
import com.vayunmathur.travel.platform.CheckoutState
import com.vayunmathur.travel.platform.StayConfirmationActions
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.TripPollState

/**
 * Stateless stay confirmation: same pending → confirmed lifecycle as
 * flights, rendered from literals by previews.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StayConfirmationScreen(
    trip: BookedTrip?,
    poll: TripPollState,
    checkout: CheckoutState,
    paying: Boolean,
    actions: StayConfirmationActions,
) {
    DetailScaffold(
        title = stringResource(if (trip != null && isTripAwaitingPayment(trip.status)) R.string.status_payment_pending else R.string.booking_confirmed),
    ) {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconCheckCircle(
                modifier = Modifier.size(64.dp).padding(top = 8.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                stringResource(if (trip != null && isTripAwaitingPayment(trip.status)) R.string.payment_pending_headline else R.string.you_re_booked),
                style = MaterialTheme.typography.headlineSmall
            )
            if (trip != null) {
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        StayConfirmationDetailRow(stringResource(R.string.booking_reference), trip.bookingReference.ifBlank { "—" }, emphasize = true)
                        HorizontalDivider()
                        StayConfirmationDetailRow(stringResource(R.string.hotel), trip.route)
                        StayConfirmationDetailRow(stringResource(R.string.check_in), TravelViewModel.prettyDate(trip.departDate))
                        StayConfirmationDetailRow(stringResource(R.string.amount_paid), formatMoney(trip.amount, trip.currency))
                        StayConfirmationDetailRow(stringResource(R.string.status_label), stringResource(tripStatusLabel(trip.status)))
                    }
                }
                if (isTripAwaitingPayment(trip.status) && isCheckoutUnexpired(trip.checkoutExpiresAt)) {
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
                    Button(
                        onClick = { actions.completePayment() },
                        enabled = !paying && checkout !is CheckoutState.Loading,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.complete_payment)) }
                }
                if (isTripPollingStatus(trip.status)) {
                    OutlinedButton(
                        onClick = { actions.refreshStatus() },
                        enabled = poll !is TripPollState.Polling,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.refresh_status)) }
                }
            }
            Button(onClick = { actions.done() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(UiR.string.done)) }
        }
    }
}

@Composable
private fun StayConfirmationDetailRow(label: String, value: String, emphasize: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
