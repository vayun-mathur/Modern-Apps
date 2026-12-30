package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.MainActivity
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.CheckoutDraft
import com.vayunmathur.fooddelivery.data.CheckoutDraftStore
import com.vayunmathur.fooddelivery.data.CheckoutResponse
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.fooddelivery.data.paymentIntentId
import com.vayunmathur.library.network.StripeCardInput
import com.vayunmathur.library.network.StripeClient
import com.vayunmathur.library.network.StripeConfirmResult
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.StripeCardSubmission
import com.vayunmathur.library.ui.StripeCheckoutConfirmOutcome
import com.vayunmathur.library.ui.StripeCheckoutController
import com.vayunmathur.library.ui.StripeCheckoutRequest
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.launch

/** The place-order card: persists the presented draft, then shows the native card checkout sheet. */
@Composable
fun CheckoutPlaceOrderCard(
    checkoutResponse: CheckoutResponse?,
    merchantId: Int,
    isPickup: Boolean,
    tipCents: Int,
    promoCode: String,
    selectedDealId: Int?,
    selectedAddress: SavedAddress?,
    deliveryInstructions: String,
    merchantName: String?,
    paying: Boolean,
    fetchingPrices: Boolean,
    payTotal: Double?,
    onPayingChange: (Boolean) -> Unit,
    stripeCheckout: StripeCheckoutController? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val buttonLabel =
        if (payTotal != null) {
            "Place Order · ${formatUsd(payTotal)}"
        } else {
            stringResource(R.string.place_order)
        }
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Button(
                onClick = {
                    val checkout = stripeCheckout ?: return@Button
                    val response = checkoutResponse ?: return@Button
                    val secret = response.clientSecret.takeIf { it.isNotBlank() } ?: return@Button
                    onPayingChange(true)
                    scope.launch {
                        // Persist presented=true BEFORE the sheet shows: death
                        // while it is up is then an unknown payment outcome,
                        // reconciled on entry — never a fresh checkout.
                        val draft =
                            CheckoutDraft(
                                merchantId = merchantId,
                                orderUuid = response.order?.uuid,
                                paymentIntentId = paymentIntentId(secret),
                                clientSecret = secret,
                                isPickup = isPickup,
                                tipCents = tipCents,
                                promoCode = promoCode,
                                dealId = selectedDealId,
                                addressId = selectedAddress?.id,
                                deliveryInstructions = deliveryInstructions,
                                paymentPresented = true,
                                savedAtMs = System.currentTimeMillis(),
                            )
                        CheckoutDraftStore.save(context, draft)
                        val presented =
                            checkout.present(
                                clientSecret = secret,
                                publishableKey = MainActivity.STRIPE_PUBLISHABLE_KEY,
                                merchantDisplayName = merchantName ?: "Food Delivery",
                                payButtonLabel = buttonLabel,
                            )
                        if (!presented) {
                            CheckoutDraftStore.save(context, draft.copy(paymentPresented = false))
                            onPayingChange(false)
                        }
                    }
                },
                enabled = !checkoutResponse?.clientSecret.isNullOrBlank() && !paying && !fetchingPrices,
                modifier = Modifier.fillMaxWidth(),
            ) {
                // Busy is encoded by the disabled button (enabled= above), no spinner icon.
                Text(buttonLabel)
            }
        }
    }
}

internal suspend fun confirmStripeCardPayment(
    request: StripeCheckoutRequest,
    card: StripeCardSubmission,
): StripeCheckoutConfirmOutcome =
    StripeClient
        .confirmCardPayment(
            publishableKey = request.publishableKey,
            clientSecret = request.clientSecret,
            card =
                StripeCardInput(
                    number = card.number,
                    expMonth = card.expMonth,
                    expYear = card.expYear,
                    cvc = card.cvc,
                    postalCode = card.postalCode,
                ),
        ).toCheckoutOutcome()

internal suspend fun checkStripePaymentStatus(request: StripeCheckoutRequest): StripeCheckoutConfirmOutcome =
    StripeClient
        .checkPaymentIntentAfterRedirect(
            publishableKey = request.publishableKey,
            clientSecret = request.clientSecret,
        ).toCheckoutOutcome()

private fun StripeConfirmResult.toCheckoutOutcome(): StripeCheckoutConfirmOutcome =
    when (this) {
        StripeConfirmResult.Succeeded,
        StripeConfirmResult.Processing,
        -> StripeCheckoutConfirmOutcome.Succeeded

        is StripeConfirmResult.RequiresRedirect ->
            StripeCheckoutConfirmOutcome.RequiresRedirect(
                redirectUrl = redirectUrl,
                returnUrl = returnUrl,
            )

        is StripeConfirmResult.Failed -> StripeCheckoutConfirmOutcome.Failed(message)
    }
