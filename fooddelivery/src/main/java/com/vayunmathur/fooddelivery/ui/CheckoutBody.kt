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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.CheckoutResponse
import com.vayunmathur.fooddelivery.data.Deal
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.StripeCheckoutController
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.paneContentMargin

/** Adaptive checkout body: two-column summary + CTA on expanded widths, stacked on compact/medium. */
@Composable
internal fun CheckoutBody(
    items: List<CartItem>,
    merchantId: Int,
    checkoutResponse: CheckoutResponse?,
    isPickup: Boolean,
    onPickupChange: (Boolean) -> Unit,
    addresses: List<SavedAddress>,
    addressesLoaded: Boolean,
    selectedAddress: SavedAddress?,
    onAddressSelect: (SavedAddress) -> Unit,
    deliveryInstructions: String,
    onInstructionsChange: (String) -> Unit,
    tipCents: Int,
    onTipChange: (Int) -> Unit,
    deals: List<Deal>,
    selectedDealId: Int?,
    onDealSelect: (Int?) -> Unit,
    promoCode: String,
    onPromoChange: (String) -> Unit,
    subtotal: Double,
    fetchingPrices: Boolean,
    paying: Boolean,
    onPayingChange: (Boolean) -> Unit,
    rewardsApplied: Double,
    payTotal: Double?,
    error: String?,
    stripeCheckout: StripeCheckoutController,
    contentPadding: PaddingValues,
) {
    val expanded = isExpandedWidth()
    val margin = paneContentMargin()
    val confirmedOrder = checkoutResponse?.order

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
            CheckoutOrderContent(
                items = items,
                isPickup = isPickup,
                onPickupChange = onPickupChange,
                addresses = addresses,
                addressesLoaded = addressesLoaded,
                selectedAddress = selectedAddress,
                onAddressSelect = onAddressSelect,
                deliveryInstructions = deliveryInstructions,
                onInstructionsChange = onInstructionsChange,
                tipCents = tipCents,
                onTipChange = onTipChange,
                deals = deals,
                selectedDealId = selectedDealId,
                onDealSelect = onDealSelect,
                promoCode = promoCode,
                onPromoChange = onPromoChange,
                subtotal = subtotal,
                fetchingPrices = fetchingPrices,
                taxesDollars = confirmedOrder?.taxesDollars,
                deliveryFeeDollars = confirmedOrder?.deliveryFeeDollars,
                feesDollars = confirmedOrder?.fees?.div(100.0),
                tipsDollars = confirmedOrder?.tipsDollars,
                rewardsApplied = rewardsApplied,
                payTotal = payTotal,
                displayTotal = confirmedOrder?.displayTotal,
                error = error,
                showTotals = false,
                contentPadding = PaddingValues(vertical = 4.dp),
                modifier = Modifier.weight(1f),
            )
            Column(
                modifier = Modifier.width(380.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        CheckoutTotals(
                            subtotal = subtotal,
                            fetchingPrices = fetchingPrices,
                            taxesDollars = confirmedOrder?.taxesDollars,
                            deliveryFeeDollars = confirmedOrder?.deliveryFeeDollars,
                            feesDollars = confirmedOrder?.fees?.div(100.0),
                            tipsDollars = confirmedOrder?.tipsDollars,
                            rewardsApplied = rewardsApplied,
                            payTotal = payTotal,
                            displayTotal = confirmedOrder?.displayTotal,
                            showLeadingDivider = false,
                        )
                        if (error != null) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                error,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                }
                CheckoutPlaceOrderCard(
                    checkoutResponse = checkoutResponse,
                    merchantId = merchantId,
                    isPickup = isPickup,
                    tipCents = tipCents,
                    promoCode = promoCode,
                    selectedDealId = selectedDealId,
                    selectedAddress = selectedAddress,
                    deliveryInstructions = deliveryInstructions,
                    merchantName = items.firstOrNull()?.merchantName,
                    paying = paying,
                    fetchingPrices = fetchingPrices,
                    payTotal = payTotal,
                    onPayingChange = onPayingChange,
                    stripeCheckout = stripeCheckout,
                )
            }
        }
    } else {
        DesktopMaxWidthContainer(modifier = Modifier.padding(contentPadding)) {
            Column(Modifier.fillMaxSize()) {
                CheckoutOrderContent(
                    items = items,
                    isPickup = isPickup,
                    onPickupChange = onPickupChange,
                    addresses = addresses,
                    addressesLoaded = addressesLoaded,
                    selectedAddress = selectedAddress,
                    onAddressSelect = onAddressSelect,
                    deliveryInstructions = deliveryInstructions,
                    onInstructionsChange = onInstructionsChange,
                    tipCents = tipCents,
                    onTipChange = onTipChange,
                    deals = deals,
                    selectedDealId = selectedDealId,
                    onDealSelect = onDealSelect,
                    promoCode = promoCode,
                    onPromoChange = onPromoChange,
                    subtotal = subtotal,
                    fetchingPrices = fetchingPrices,
                    taxesDollars = confirmedOrder?.taxesDollars,
                    deliveryFeeDollars = confirmedOrder?.deliveryFeeDollars,
                    feesDollars = confirmedOrder?.fees?.div(100.0),
                    tipsDollars = confirmedOrder?.tipsDollars,
                    rewardsApplied = rewardsApplied,
                    payTotal = payTotal,
                    displayTotal = confirmedOrder?.displayTotal,
                    error = error,
                    contentPadding = PaddingValues(horizontal = margin, vertical = 16.dp),
                    modifier = Modifier.weight(1f),
                )
                CheckoutPlaceOrderCard(
                    checkoutResponse = checkoutResponse,
                    merchantId = merchantId,
                    isPickup = isPickup,
                    tipCents = tipCents,
                    promoCode = promoCode,
                    selectedDealId = selectedDealId,
                    selectedAddress = selectedAddress,
                    deliveryInstructions = deliveryInstructions,
                    merchantName = items.firstOrNull()?.merchantName,
                    paying = paying,
                    fetchingPrices = fetchingPrices,
                    payTotal = payTotal,
                    onPayingChange = onPayingChange,
                    stripeCheckout = stripeCheckout,
                    modifier = Modifier.padding(horizontal = margin, vertical = 16.dp),
                )
            }
        }
    }
}
