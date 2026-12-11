package com.vayunmathur.travel.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.AssistChip
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ElevatedCard
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberIs24Hour
import com.vayunmathur.library.util.sharedContainer
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.travel.R
import com.vayunmathur.travel.network.OfferDto
import com.vayunmathur.travel.network.SliceDto
import com.vayunmathur.travel.platform.OfferReviewActions
import com.vayunmathur.travel.platform.OfferReviewState

/**
 * Stateless offer review: the verified fare, its slices, policies and total.
 * Rendered from literals by previews (with no `expiresAt`, so no countdown).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfferReviewScreen(
    offerId: String,
    state: OfferReviewState,
    airlineName: (String) -> String,
    actions: OfferReviewActions,
) {
    AppScaffold(
        title = stringResource(R.string.review_flight),
        onNavigateBack = { actions.back() },
        isRefreshing = state.loading,
    ) { padding ->
        val offer = state.offer
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (offer == null) {
                    StatusBox(loading = state.loading, error = state.error, isEmpty = !state.loading)
                    return@Column
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AirlineLogo(
                        offer.ownerLogoUrl,
                        offer.ownerIata,
                        size = 40.dp,
                        modifier = Modifier.sharedContainer("travel-offer-logo-$offerId"),
                    )
                    Text(
                        offer.owner.ifBlank { stringResource(R.string.flight) },
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .sharedText("travel-offer-owner-$offerId"),
                    )
                }

                val chips = conditionsLabels(offer.conditions)
                if (chips.isNotEmpty() || offer.fareBrand.isNotBlank()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (offer.fareBrand.isNotBlank()) {
                            AssistChip(onClick = {}, label = { Text(offer.fareBrand) })
                        }
                        chips.forEach { AssistChip(onClick = {}, label = { Text(it) }) }
                    }
                }

                if (offer.expiresAt.isNotBlank()) {
                    val remaining = rememberSecondsUntil(offer.expiresAt)
                    LaunchedEffect(remaining <= 0L) {
                        if (remaining <= 0L) actions.refreshOffer(offer.offerId)
                    }
                    Text(
                        if (remaining <= 0L) {
                            stringResource(R.string.refreshing_price)
                        } else {
                            stringResource(R.string.price_held, formatCountdown(remaining))
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                offer.slices.forEachIndexed { index, slice ->
                    SliceDetailCard(
                        title = if (offer.slices.size > 1) {
                            stringResource(if (index == 0) R.string.outbound else R.string.return_label)
                        } else {
                            stringResource(R.string.itinerary)
                        },
                        slice = slice,
                    )
                }

                OfferPoliciesCard(offer)
                OperatingCarrierCard(offer, airlineName)

                PriceSummaryCard(offer)

                state.error?.let { err ->
                    Text(
                        err,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }

                Button(
                    onClick = { actions.continueToPassengers(offer) },
                    enabled = !state.loading && state.error == null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.continue_action)) }
            }
        }
    }
}

@Composable
private fun OfferPoliciesCard(offer: OfferDto) {
    val baggage = offer.baggageSummary
    if (offer.refundPolicy.isBlank() && offer.changePolicy.isBlank() && baggage.isBlank()) return
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.fare_policies),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { heading() },
            )
            if (baggage.isNotBlank()) {
                Text(
                    stringResource(R.string.bags, baggage),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (offer.refundPolicy.isNotBlank()) {
                Text(
                    stringResource(R.string.refund_policy, offer.refundPolicy),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (offer.changePolicy.isNotBlank()) {
                Text(
                    stringResource(R.string.change_policy, offer.changePolicy),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun OperatingCarrierCard(offer: OfferDto, airlineName: (String) -> String) {
    val operated = offer.slices.flatMap { it.segments }
        .filter { it.operatingCarrierIata.isNotBlank() && it.operatingCarrierIata != it.carrierIata }
        .distinctBy { it.operatingCarrierIata to it.carrierIata }
    if (operated.isEmpty()) return
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            operated.forEach { seg ->
                val operating = airlineName(seg.operatingCarrierIata)
                val flight = listOf(seg.carrierIata + seg.flightNumber).filter { it.isNotBlank() }
                    .joinToString(" ")
                Text(
                    if (flight.isNotBlank()) {
                        stringResource(R.string.operated_by_flight, operating, flight)
                    } else {
                        stringResource(R.string.operated_by, operating)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SliceDetailCard(title: String, slice: SliceDto) {
    val is24 = rememberIs24Hour()
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    listOf(stopsLabel(slice.stops), formatDuration(slice.durationMinutes))
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            slice.segments.forEach { seg ->
                Column {
                    Text(
                        "${seg.origin} ${formatTime(seg.departureAt, is24)}  →  ${seg.destination} ${formatTime(seg.arrivalAt, is24)}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val carrier = listOf(seg.carrier, seg.flightNumber).filter { it.isNotBlank() }.joinToString(" ")
                    val detail = listOf(carrier, seg.aircraft, seg.cabinClass).filter { it.isNotBlank() }.joinToString(" · ")
                    if (detail.isNotBlank()) {
                        Text(
                            detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val bags = seg.baggages.filter { it.quantity > 0 }.joinToString(" · ") { it.label }
                    if (bags.isNotBlank()) {
                        Text(
                            stringResource(R.string.bags, bags),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PriceSummaryCard(offer: OfferDto) {
    val is24 = rememberIs24Hour()
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.total),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    formatMoney(offer.totalAmount, offer.currency),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (offer.expiresAt.isNotBlank()) {
                HorizontalDivider()
                Text(
                    stringResource(R.string.offer_held_until_price_may_change, formatInstantTime(offer.expiresAt, is24)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
