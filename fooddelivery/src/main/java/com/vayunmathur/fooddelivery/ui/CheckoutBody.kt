package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.FulfillmentMode
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.fooddelivery.network.FoodCheckoutSession
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.paneContentMargin

/** Stateless hosted UCP checkout layout for [CheckoutScreen] and screenshot previews. */
@Composable
internal fun CheckoutBody(
    items: List<CartItem>,
    fulfillmentMode: FulfillmentMode,
    onFulfillmentChange: (FulfillmentMode) -> Unit,
    scheduledAt: String,
    onScheduledAtChange: (String) -> Unit,
    addresses: List<SavedAddress>,
    addressesLoaded: Boolean,
    selectedAddress: SavedAddress?,
    onAddressSelect: (SavedAddress) -> Unit,
    session: FoodCheckoutSession?,
    submitting: Boolean,
    errorMessage: String?,
    onCreateCheckout: () -> Unit,
    onContinueCheckout: () -> Unit,
    onViewOrders: () -> Unit,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val expanded = isExpandedWidth()
    val margin = paneContentMargin()
    val subtotalCents = items.sumOf { it.lineTotalCents }
    val canStartCheckout =
        items.isNotEmpty() &&
            !submitting &&
            (fulfillmentMode == FulfillmentMode.PICKUP || selectedAddress != null)

    if (items.isEmpty() && session == null) {
        EmptyState(
            title = stringResource(R.string.your_cart_is_empty),
            message = stringResource(R.string.add_items_from_a_restaurant),
            modifier = Modifier.fillMaxSize().padding(contentPadding),
        )
        return
    }

    if (expanded) {
        Row(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(contentPadding)
                    .padding(horizontal = margin, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CheckoutFormSections(
                    items = items,
                    fulfillmentMode = fulfillmentMode,
                    onFulfillmentChange = onFulfillmentChange,
                    scheduledAt = scheduledAt,
                    onScheduledAtChange = onScheduledAtChange,
                    addresses = addresses,
                    addressesLoaded = addressesLoaded,
                    selectedAddress = selectedAddress,
                    onAddressSelect = onAddressSelect,
                    locked = session != null,
                )
            }
            Column(
                modifier = Modifier.width(380.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CheckoutActionCard(
                    subtotalCents = subtotalCents,
                    session = session,
                    submitting = submitting,
                    canStartCheckout = canStartCheckout,
                    errorMessage = errorMessage,
                    onCreateCheckout = onCreateCheckout,
                    onContinueCheckout = onContinueCheckout,
                    onViewOrders = onViewOrders,
                )
            }
        }
    } else {
        DesktopMaxWidthContainer(modifier = Modifier.padding(contentPadding)) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = margin, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CheckoutFormSections(
                    items = items,
                    fulfillmentMode = fulfillmentMode,
                    onFulfillmentChange = onFulfillmentChange,
                    scheduledAt = scheduledAt,
                    onScheduledAtChange = onScheduledAtChange,
                    addresses = addresses,
                    addressesLoaded = addressesLoaded,
                    selectedAddress = selectedAddress,
                    onAddressSelect = onAddressSelect,
                    locked = session != null,
                )
                CheckoutActionCard(
                    subtotalCents = subtotalCents,
                    session = session,
                    submitting = submitting,
                    canStartCheckout = canStartCheckout,
                    errorMessage = errorMessage,
                    onCreateCheckout = onCreateCheckout,
                    onContinueCheckout = onContinueCheckout,
                    onViewOrders = onViewOrders,
                )
            }
        }
    }
}

@Composable
private fun CheckoutFormSections(
    items: List<CartItem>,
    fulfillmentMode: FulfillmentMode,
    onFulfillmentChange: (FulfillmentMode) -> Unit,
    scheduledAt: String,
    onScheduledAtChange: (String) -> Unit,
    addresses: List<SavedAddress>,
    addressesLoaded: Boolean,
    selectedAddress: SavedAddress?,
    onAddressSelect: (SavedAddress) -> Unit,
    locked: Boolean,
) {
    CheckoutOrderSummary(items = items)
    CheckoutOrderTypePicker(
        fulfillmentMode = fulfillmentMode,
        onFulfillmentChange = onFulfillmentChange,
        enabled = !locked,
    )
    if (fulfillmentMode == FulfillmentMode.DELIVERY) {
        CheckoutAddressPicker(
            addresses = addresses,
            addressesLoaded = addressesLoaded,
            selectedAddress = selectedAddress,
            onSelect = onAddressSelect,
            enabled = !locked,
        )
    }
    CheckoutSchedulePicker(
        scheduledAt = scheduledAt,
        onScheduledAtChange = onScheduledAtChange,
        enabled = !locked,
    )
}

@Composable
private fun CheckoutActionCard(
    subtotalCents: Long,
    session: FoodCheckoutSession?,
    submitting: Boolean,
    canStartCheckout: Boolean,
    errorMessage: String?,
    onCreateCheckout: () -> Unit,
    onContinueCheckout: () -> Unit,
    onViewOrders: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CheckoutTotals(
                subtotalCents = subtotalCents,
                totals = session?.totals.orEmpty(),
                submitting = submitting,
            )
            if (errorMessage != null) {
                Text(
                    text = errorMessage,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (session == null) {
                Text(
                    text = stringResource(R.string.hosted_checkout_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onCreateCheckout,
                    enabled = canStartCheckout,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (submitting) {
                            stringResource(R.string.preparing_checkout)
                        } else {
                            stringResource(R.string.checkout)
                        },
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.checkout_session_ready),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (session.continueUrl.isNotBlank()) {
                    Button(
                        onClick = onContinueCheckout,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.continue_checkout))
                    }
                }
                OutlinedButton(
                    onClick = onViewOrders,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.view_orders))
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}
