package com.vayunmathur.library.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue

/** Imperative handle for presenting [StripeCheckoutSheet] from click handlers and effects. */
class StripeCheckoutController internal constructor(
    private val onPresent: (StripeCheckoutRequest) -> Unit,
) {
    /**
     * Validates [clientSecret] and [publishableKey] and opens [StripeCheckoutSheet].
     * Returns `false` without presenting when either credential is blank or malformed.
     */
    fun present(
        clientSecret: String,
        publishableKey: String,
        merchantDisplayName: String,
        payButtonLabel: String = "",
    ): Boolean {
        if (!StripeCheckoutFormValidation.isValidRequest(clientSecret, publishableKey)) return false
        onPresent(
            StripeCheckoutRequest(
                clientSecret = clientSecret,
                publishableKey = publishableKey,
                merchantDisplayName = merchantDisplayName,
                payButtonLabel = payButtonLabel,
            ),
        )
        return true
    }
}

/**
 * Remembers a [StripeCheckoutController] and hosts [StripeCheckoutSheet] whenever a checkout
 * request is active. Credentials and card fields stay strictly in transient memory (never SavedState).
 */
@Composable
fun rememberStripeCheckout(
    onConfirm: suspend (StripeCheckoutRequest, StripeCardSubmission) -> StripeCheckoutConfirmOutcome,
    onCheckStatus: suspend (StripeCheckoutRequest) -> StripeCheckoutConfirmOutcome,
    onResult: (StripeCheckoutResult) -> Unit,
): StripeCheckoutController {
    val latestOnConfirm by rememberUpdatedState(onConfirm)
    val latestOnCheckStatus by rememberUpdatedState(onCheckStatus)
    val callback by rememberUpdatedState(onResult)
    var activeRequest by remember { mutableStateOf<StripeCheckoutRequest?>(null) }
    val controller = remember { StripeCheckoutController { activeRequest = it } }
    activeRequest?.let { request ->
        StripeCheckoutSheet(
            request = request,
            onConfirm = { req, card -> latestOnConfirm(req, card) },
            onCheckStatus = { req -> latestOnCheckStatus(req) },
            onResult = { result ->
                activeRequest = null
                callback(result)
            },
        )
    }
    return controller
}
