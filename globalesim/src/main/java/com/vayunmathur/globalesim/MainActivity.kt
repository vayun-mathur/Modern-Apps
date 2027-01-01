package com.vayunmathur.globalesim

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.globalesim.platform.EsimViewModel
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaActivity

/** Main Activity: a ma activity implementation for main activity. */
class MainActivity : MaActivity() {
    override val hideOverlayWindows: Boolean = true
    override val hideRecentsScreenshot: Boolean = true

    private val viewModel: EsimViewModel by viewModels()

    override fun onCreateBeforeContent() {
        // First-party backend (api.maproj.org, Cloudflare) and Stripe REST API
        // (api.stripe.com, DigiCert Global Root G2) are covered by STANDARD.
        // The reseller vendor is never contacted here — all vendor calls stay
        // server-side behind /esim/v1/*.
        NetworkClient.init(this, TrustBundle.STANDARD)
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshActiveNetwork()
    }

    @Composable
    override fun Content() {
        Navigation(viewModel)
    }
}
