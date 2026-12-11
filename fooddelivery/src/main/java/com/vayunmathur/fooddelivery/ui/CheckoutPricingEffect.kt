package com.vayunmathur.fooddelivery.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.vayunmathur.fooddelivery.BuildConfig
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.CheckoutAddress
import com.vayunmathur.fooddelivery.data.CheckoutCartItem
import com.vayunmathur.fooddelivery.data.CheckoutRequest
import com.vayunmathur.fooddelivery.data.CheckoutResponse
import com.vayunmathur.fooddelivery.data.Customer
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.fooddelivery.network.BitesOrders
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.delay

/** Re-prices the checkout on the server whenever a pricing input changes. */
@Composable
fun CheckoutPricingEffect(
    items: List<CartItem>,
    merchantId: Int,
    canFetch: Boolean,
    orderSuccess: Boolean,
    isPickup: Boolean,
    tipCents: Int,
    selectedAddress: SavedAddress?,
    promoCode: String,
    customer: Customer?,
    selectedDealId: Int?,
    deliveryInstructions: String,
    lastOrderUuid: String?,
    onCheckoutResponseChange: (CheckoutResponse?) -> Unit,
    onErrorChange: (String?) -> Unit,
    onFetchingPricesChange: (Boolean) -> Unit,
    onLastOrderUuidChange: (String?) -> Unit,
) {
    // The cart lines are mapped in composition (not inside the effect) so a mutated
    // snapshot cart recomposes this effect with a structurally new key. Modifiers
    // already carry their group id, price and quantity from selection time, so they
    // go over the wire exactly as the reference cart stores them.
    val cartItems = items.map { item ->
        CheckoutCartItem(
            itemId = item.menuItem.id,
            quantity = item.quantity,
            specialInstructions = item.specialInstructions,
            modifiers = item.selectedModifiers,
        )
    }
    // Every input baked into the request below must be a key: deliveryInstructions
    // is not a pricing input, but this effect is the only place the checkout (and
    // its draft order / PaymentIntent) is created, so without it as a key, typing
    // instructions after the first pricing pass silently never reaches the server.
    // The cart lines and merchant are pricing inputs proper: without them, changing
    // the cart while checkout is composed (or the saved cart landing after entry)
    // never re-prices, and Place Order keeps presenting the stale PaymentIntent
    // while the on-screen subtotal follows the new cart.
    LaunchedEffect(
        cartItems, merchantId, canFetch,
        isPickup, tipCents, selectedAddress?.id, promoCode, customer?.uuid, selectedDealId,
        deliveryInstructions,
    ) {
        if (!canFetch) {
            // No priced checkout may outlive the cart/address that priced it:
            // emptying the cart must drop the old total and its PaymentIntent
            // instead of leaving them presentable.
            onCheckoutResponseChange(null)
            onFetchingPricesChange(false)
            return@LaunchedEffect
        }
        if (orderSuccess) return@LaunchedEffect
        AppInit.awaitReady()
        onCheckoutResponseChange(null)
        onErrorChange(null)
        onFetchingPricesChange(true)
        delay(400)
        val addr = if (!isPickup) selectedAddress?.let { a ->
            CheckoutAddress(
                addressStreet = a.addressStreet,
                addressCity = a.addressCity,
                addressState = a.addressState,
                addressZip = a.addressZip,
                addressUnit = a.aptUnit,
                latitude = a.latitude,
                longitude = a.longitude,
            )
        } else null
        val request = CheckoutRequest(
            cartItems = cartItems,
            address = addr,
            isPickup = isPickup,
            tips = tipCents,
            promoCode = promoCode.trim().ifBlank { null },
            dealId = selectedDealId,
            deliveryInstructions = deliveryInstructions.trim().ifBlank { null },
            gateCode = selectedAddress?.gateCode?.ifBlank { null },
            uuid = lastOrderUuid,
            firstName = customer?.firstName?.ifBlank { null },
            lastName = customer?.lastName?.ifBlank { null },
            email = customer?.email?.ifBlank { null },
            phone = customer?.phone?.ifBlank { null },
        )
        // Entry reconciliation may have restored a placed order meanwhile; never
        // create a fresh draft for an order that already went through.
        if (orderSuccess) { onFetchingPricesChange(false); return@LaunchedEffect }
        val response = BitesOrders.checkout(merchantId, request)
        if (BuildConfig.DEV_BUILD) {
            Log.dev(
                "Checkout",
                "orderId=${response?.order?.id} hasSecret=${!response?.clientSecret.isNullOrBlank()} " +
                    "serviceable=${response?.isServiceable}",
            )
            response?.order?.let { o ->
                Log.dev(
                    "Checkout",
                    "order: foodTotal=${o.foodTotal} taxes=${o.taxes} deliveryFee=${o.deliveryFee} " +
                        "fees=${o.fees} tips=${o.tips} displayTotal=${o.displayTotal}",
                )
            }
        }
        // Reuse the draft order on the next re-price; drop it if this call failed so we
        // don't keep asking the server to update an order it can't find.
        onLastOrderUuidChange(response?.order?.uuid)
        if (response == null) {
            onErrorChange("Couldn't load pricing")
        } else if (!response.isServiceable) {
            onErrorChange("Delivery unavailable for this address")
        } else {
            onCheckoutResponseChange(response)
        }
        onFetchingPricesChange(false)
    }
}
