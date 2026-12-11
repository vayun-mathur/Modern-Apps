package com.vayunmathur.shop.platform

import android.content.Context
import com.vayunmathur.shop.data.CartLine
import com.vayunmathur.shop.data.CheckoutInputs
import com.vayunmathur.shop.data.CheckoutIntentStore
import com.vayunmathur.shop.data.InFlightCheckout
import com.vayunmathur.shop.data.NativeCheckoutState
import com.vayunmathur.shop.data.OrderStore
import com.vayunmathur.shop.data.PlacedOrder
import com.vayunmathur.shop.domain.MerchantUrls
import com.vayunmathur.shop.domain.NativeCheckoutCoordinator
import com.vayunmathur.shop.domain.PendingCheckoutSink

/** Result of preparing or restoring a one-tap merchant checkout session. */
internal sealed interface CheckoutLaunchOutcome {
    data class Ready(
        val continueUrl: String,
    ) : CheckoutLaunchOutcome

    data class Failed(
        val message: String,
    ) : CheckoutLaunchOutcome
}

/**
 * Coordinates one-tap session creation, launch reconciliation, and staleness checks
 * over [NativeCheckoutCoordinator] and [CheckoutIntentStore].
 */
internal object ShopCheckoutSession {
    private const val UNCERTAIN_MSG = "Checkout may have started. Check Orders or the store."
    private const val CART_CHANGED_MSG = "Cart changed during checkout. Try again."
    private const val NO_CHECKOUT_MSG = "Store didn't return a checkout. Try again."

    suspend fun prepare(
        coordinator: NativeCheckoutCoordinator,
        context: Context,
        platformId: String,
        shop: String,
        lines: List<CartLine>,
        currentCart: () -> List<CartLine>,
        inputsFor: (NativeCheckoutState) -> CheckoutInputs?,
    ): CheckoutLaunchOutcome {
        AppInit.awaitReady()
        val inFlight =
            CheckoutIntentStore
                .get(context)
                ?.takeIf { it.platformId == platformId && it.shopDomain == shop }
        return if (inFlight != null) {
            resumeInFlight(coordinator, context, inFlight, currentCart)
        } else {
            createFresh(coordinator, context, platformId, shop, lines, currentCart, inputsFor)
        }
    }

    suspend fun reconcileInFlight(
        coordinator: NativeCheckoutCoordinator,
        context: Context,
    ) {
        val record = CheckoutIntentStore.get(context) ?: return
        coordinator.restore(record)
        if (!record.checkoutId.isNullOrBlank()) {
            AppInit.awaitReady()
            coordinator.reconcile(record.platformId, record.shopDomain)
        }
    }

    suspend fun clearIfMatching(
        coordinator: NativeCheckoutCoordinator,
        context: Context,
        order: PlacedOrder,
    ) {
        val inFlight = CheckoutIntentStore.get(context) ?: return
        if (inFlight.matchesOrder(order)) {
            CheckoutIntentStore.clear(context, order.platformId, order.shopDomain)
            coordinator.forget(order.platformId, order.shopDomain)
        }
    }

    private suspend fun resumeInFlight(
        coordinator: NativeCheckoutCoordinator,
        context: Context,
        inFlight: InFlightCheckout,
        currentCart: () -> List<CartLine>,
    ): CheckoutLaunchOutcome {
        coordinator.restore(inFlight)
        if (inFlight.checkoutId.isNullOrBlank()) {
            return CheckoutLaunchOutcome.Failed(UNCERTAIN_MSG)
        }
        coordinator.reconcile(inFlight.platformId, inFlight.shopDomain)
        val restored = coordinator.stateFor(inFlight.platformId, inFlight.shopDomain)
        return resolveOutcome(coordinator, context, inFlight.platformId, inFlight.shopDomain, restored, currentCart)
    }

    private suspend fun createFresh(
        coordinator: NativeCheckoutCoordinator,
        context: Context,
        platformId: String,
        shop: String,
        lines: List<CartLine>,
        currentCart: () -> List<CartLine>,
        inputsFor: (NativeCheckoutState) -> CheckoutInputs?,
    ): CheckoutLaunchOutcome {
        val sink = PendingCheckoutSink { OrderStore.add(context, it) }
        // A handoff URL may be single-use, so every tap starts a new session.
        coordinator.forget(platformId, shop)
        val initial = coordinator.stateFor(platformId, shop) ?: NativeCheckoutState(platformId, shop)
        val inputs = inputsFor(initial)
        if (inputs != null) {
            coordinator.edit(platformId, shop, inputs)
            coordinator.submit(platformId, shop, lines, sink)
        }
        val state = coordinator.stateFor(platformId, shop)
        return resolveOutcome(coordinator, context, platformId, shop, state, currentCart)
    }

    private suspend fun resolveOutcome(
        coordinator: NativeCheckoutCoordinator,
        context: Context,
        platformId: String,
        shop: String,
        state: NativeCheckoutState?,
        currentCart: () -> List<CartLine>,
    ): CheckoutLaunchOutcome {
        if (sessionCartChanged(state, platformId, shop, currentCart())) {
            CheckoutIntentStore.clear(context, platformId, shop)
            coordinator.forget(platformId, shop)
            return CheckoutLaunchOutcome.Failed(CART_CHANGED_MSG)
        }
        val url = state?.checkout?.continueUrl?.let(MerchantUrls::httpsUrl) ?: state?.handoffUrl
        return if (url != null) {
            CheckoutLaunchOutcome.Ready(url)
        } else {
            CheckoutLaunchOutcome.Failed(state?.message ?: NO_CHECKOUT_MSG)
        }
    }

    private fun NativeCheckoutCoordinator.stateFor(
        platformId: String,
        shop: String,
    ): NativeCheckoutState? = snapshot.firstOrNull { it.platformId == platformId && it.shopDomain == shop }

    /**
     * True when a created/restored session no longer represents the cart. The cart stays
     * editable while a create/reconcile is in flight, so a stale session must not open
     * for payment.
     */
    private fun sessionCartChanged(
        state: NativeCheckoutState?,
        platformId: String,
        shop: String,
        cart: List<CartLine>,
    ): Boolean {
        if (state?.checkout == null || state.submittedLines.isEmpty()) return false
        val current = cart.filter { it.platformId == platformId && it.shopDomain == shop }
        return state.submittedLines.variantQuantities() != current.variantQuantities()
    }

    private fun List<CartLine>.variantQuantities(): Map<String, Int> =
        groupBy { it.variantId }.mapValues { (_, group) -> group.sumOf { it.quantity } }

    private fun InFlightCheckout.matchesOrder(order: PlacedOrder): Boolean {
        val sameStore = platformId == order.platformId && shopDomain == order.shopDomain
        val sameSession = checkoutId.isNullOrBlank() || checkoutId == order.checkoutId
        return sameStore && sameSession
    }
}
