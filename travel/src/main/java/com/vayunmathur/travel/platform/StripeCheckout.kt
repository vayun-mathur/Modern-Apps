package com.vayunmathur.travel.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.vayunmathur.library.network.StripeCardInput
import com.vayunmathur.library.network.StripeClient
import com.vayunmathur.library.network.StripeConfirmResult
import com.vayunmathur.library.ui.StripeCheckoutConfirmOutcome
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
 * Presents the native in-app Compose card checkout sheet for a server-issued payment
 * intent, confirming through [StripeClient] over `NetworkClient`. The publishable key
 * comes with each checkout because it must match the account and environment the intent
 * was created on.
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
        rememberStripeCheckout(
            onConfirm = { request, card ->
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
            },
            onCheckStatus = { request ->
                StripeClient
                    .checkPaymentIntentAfterRedirect(
                        publishableKey = request.publishableKey,
                        clientSecret = request.clientSecret,
                    ).toCheckoutOutcome()
            },
        ) { result ->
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
