package com.vayunmathur.travel.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ElevatedCard
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconCheckCircle
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedCard
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.R
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.network.ChangeOfferDto
import com.vayunmathur.travel.network.SliceDto
import com.vayunmathur.travel.platform.ChangeActions
import com.vayunmathur.travel.platform.ChangeState
import com.vayunmathur.travel.platform.OrderDetailState
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.library.ui.R as UiR

/**
 * Stateless change-flight flow: pick a slice + new date (via the shared
 * date-picker dialog route), then price/confirm an alternative. Rendered
 * from literals by previews.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangeScreen(
    detail: OrderDetailState,
    change: ChangeState,
    backStack: NavBackStack<Route>,
    actions: ChangeActions,
) {
    var selectedSliceIndex by rememberSaveable { mutableIntStateOf(0) }
    var newDate by rememberSaveable { mutableStateOf("") }

    AppScaffold(
        title = stringResource(R.string.change_flights),
        onNavigateBack = { actions.back() },
        isRefreshing = detail.loading || change.loading,
    ) { padding ->
        val order = detail.order
        val changeError = change.error
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (change.done) {
                    IconCheckCircle(
                        modifier = Modifier.size(64.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(stringResource(R.string.change_confirmed), style = MaterialTheme.typography.headlineSmall)
                    Button(
                        onClick = { actions.done() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(UiR.string.done)) }
                    return@Column
                }

                if (order == null) {
                    StatusBox(loading = detail.loading, error = detail.error, isEmpty = !detail.loading)
                    return@Column
                }

                if (!change.requested) {
                    Text(
                        stringResource(R.string.pick_a_flight_to_change),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.fillMaxWidth().semantics { heading() },
                    )
                    order.slices.forEachIndexed { index, slice ->
                        SliceChoice(slice, selected = index == selectedSliceIndex) { selectedSliceIndex = index }
                    }
                    val today = remember { todayLocal() }
                    DateField(
                        stringResource(R.string.new_date),
                        newDate,
                        onDate = { newDate = it },
                        backStack = backStack,
                        resultKey = "travel-change-date",
                        modifier = Modifier.fillMaxWidth(),
                        minDate = today,
                    )
                    Button(
                        onClick = {
                            val slice = order.slices.getOrNull(selectedSliceIndex)
                            if (slice != null) actions.requestChange(slice, newDate)
                        },
                        enabled = newDate.isNotBlank() &&
                            order.slices.getOrNull(selectedSliceIndex)?.id?.isNotBlank() == true,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.find_change_options)) }
                } else {
                    if (change.loading) {
                        StatusBox(loading = true, error = null, isEmpty = false)
                    } else if (changeError != null) {
                        Text(
                            changeError,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    } else if (change.offers.isEmpty()) {
                        Text(
                            stringResource(R.string.no_change_options_available),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            stringResource(R.string.change_options),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.fillMaxWidth().semantics { heading() },
                        )
                        change.checkoutUrl?.let {
                            Text(
                                stringResource(R.string.change_payment_needed),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (change.polling) {
                            Text(
                                stringResource(R.string.change_processing),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                        change.offers.forEach { offer ->
                            ChangeOfferCard(
                                offer = offer,
                                price = if (change.pricingOfferId == offer.id) change.price else null,
                                pricing = change.loading && change.pricingOfferId == offer.id,
                                confirming = change.confirming,
                                onPrice = { actions.priceChange(offer) },
                                onConfirm = { actions.confirmChange(offer) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SliceChoice(slice: SliceDto, selected: Boolean, onClick: () -> Unit) {
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics(mergeDescendants = true) {},
    ) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${slice.origin} → ${slice.destination}",
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    TravelViewModel.prettyDate(slice.departureAt.take(10)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selected) {
                IconCheckCircle(tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun ChangeOfferCard(
    offer: ChangeOfferDto,
    price: com.vayunmathur.travel.network.ChangePriceDto?,
    pricing: Boolean,
    confirming: Boolean,
    onPrice: () -> Unit,
    onConfirm: () -> Unit,
) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            offer.slices.forEach { slice ->
                Text(
                    "${slice.origin} → ${slice.destination} · ${TravelViewModel.prettyDate(slice.departureAt.take(10))}",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (!offer.description.isBlank()) {
                Text(
                    offer.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider()
            val priced = price != null
            val amount = price?.amount ?: offer.changeTotalAmount
            val currency = price?.currency?.ifBlank { null } ?: offer.changeTotalCurrency
            val diff = amount.toDoubleOrNull() ?: 0.0
            Text(
                when {
                    !priced && offer.changeTotalAmount.isBlank() -> stringResource(R.string.pricing_change)
                    diff > 0 -> stringResource(R.string.extra_to_pay, formatMoney(amount, currency))
                    diff < 0 -> stringResource(R.string.refund_1, formatMoney((-diff).toString(), currency))
                    else -> stringResource(R.string.no_price_change)
                },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            if (priced && price.outcome.isNotBlank()) {
                Text(
                    when (price.outcome) {
                        "pay" -> stringResource(R.string.extra_to_pay, formatMoney(price.amount, price.currency))
                        "refund" -> stringResource(R.string.refund_1, formatMoney(price.amount, price.currency))
                        else -> stringResource(R.string.no_price_change)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!priced) {
                Button(onClick = onPrice, enabled = !pricing, modifier = Modifier.fillMaxWidth()) {
                    Text(if (pricing) stringResource(R.string.pricing_change) else stringResource(R.string.price_and_select))
                }
            } else {
                Button(onClick = onConfirm, enabled = !confirming, modifier = Modifier.fillMaxWidth()) {
                    Text(if (confirming) stringResource(R.string.confirming) else stringResource(R.string.select_confirm))
                }
            }
        }
    }
}
