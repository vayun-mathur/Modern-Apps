package com.vayunmathur.travel.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.vayunmathur.library.ui.StripeCheckoutController
import com.vayunmathur.library.ui.StripeCheckoutResult
import com.vayunmathur.library.ui.rememberStripeCheckout

/** Outcome of the in-app card payment sheet. */
sealed interface CardPaymentResult {
    /** Singleton holding completed state and operations. */
    data object Completed : CardPaymentResult

    /** Singleton holding canceled state and operations. */
    data object Canceled : CardPaymentResult

    /** Immutable value describing failed; carries message. */
    data class Failed(
        val message: String,
    ) : CardPaymentResult
}

/**
 * Presents the in-app Stripe.js WebView checkout sheet for a server-issued payment
 * intent. The publishable key comes with each checkout because it must match the
 * account and environment the intent was created on.
 */
class CardPayment internal constructor(
    private val controller: StripeCheckoutController,
) {
    /** Returns false (without presenting) when the checkout lacks valid payment details. */
    fun present(
        clientSecret: String,
        publishableKey: String,
    ): Boolean =
        controller.present(
            clientSecret = clientSecret,
            publishableKey = publishableKey,
            merchantDisplayName = MERCHANT_DISPLAY_NAME,
        )

    private companion object {
        const val MERCHANT_DISPLAY_NAME = "Travel"
    }
}

@Composable
fun rememberCardPayment(onResult: (CardPaymentResult) -> Unit): CardPayment {
    val callback by rememberUpdatedState(onResult)
    val controller =
        rememberStripeCheckout { result ->
            callback(
                when (result) {
                    is StripeCheckoutResult.Completed -> CardPaymentResult.Completed
                    is StripeCheckoutResult.Canceled -> CardPaymentResult.Canceled
                    is StripeCheckoutResult.Failed -> CardPaymentResult.Failed(result.message)
                },
            )
        }
    return remember(controller) { CardPayment(controller) }
}
