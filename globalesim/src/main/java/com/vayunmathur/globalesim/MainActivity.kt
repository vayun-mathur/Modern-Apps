package com.vayunmathur.globalesim

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.stripe.android.payments.paymentlauncher.PaymentLauncher
import com.stripe.android.payments.paymentlauncher.PaymentResult
import com.vayunmathur.globalesim.platform.EsimViewModel
import com.vayunmathur.globalesim.ui.CardPaymentLaunchers
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost

/** Main Activity: a ma activity implementation for main activity. */
class MainActivity : MaActivity() {
    private val viewModel: EsimViewModel by viewModels()

    /**
     * Stripe card launcher. Created here in onCreate (before STARTED) because
     * ActivityResult registration after STARTED throws — it must never be
     * created in tab composition, which the pager can run after RESUMED.
     * Uses the no-key overload (reads PaymentConfiguration lazily per
     * transaction; the purchase flow inits it from /esim/v1/stripe-key).
     * Results route straight into the ViewModel; its one-shot `message` is
     * already rendered by the tab host.
     */
    private lateinit var paymentLaunchers: CardPaymentLaunchers

    override fun onCreateBeforeContent() {
        // First-party backend only (api.maproj.org): Cloudflare Universal SSL
        // roots in FIRST_PARTY. The reseller vendor is never contacted here —
        // all vendor calls stay server-side behind /esim/v1/*.
        NetworkClient.init(this, TrustBundle.FIRST_PARTY)
        val paymentLauncher =
            PaymentLauncher.create(this) { result ->
                when (result) {
                    is PaymentResult.Completed -> {
                        viewModel.notifyMessage(getString(R.string.payment_complete))
                        viewModel.finishCardPurchase(true)
                    }
                    is PaymentResult.Canceled -> viewModel.finishCardPurchase(false)
                    is PaymentResult.Failed -> {
                        Log.error(TAG, "Card payment failed: ${result.throwable::class.simpleName}")
                        viewModel.finishCardPurchaseWithError(
                            result.throwable.localizedMessage?.takeIf { it.isNotBlank() }
                                ?: getString(R.string.payment_failed),
                        )
                    }
                }
            }
        paymentLaunchers = CardPaymentLaunchers(paymentLauncher)
    }

    @Composable
    override fun Content() {
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            Navigation(viewModel, paymentLaunchers)
        }
    }

    private companion object {
        const val TAG = "GlobalEsimMain"
    }
}
