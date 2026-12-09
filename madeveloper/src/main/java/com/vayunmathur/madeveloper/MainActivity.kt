package com.vayunmathur.madeveloper

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.madeveloper.platform.MaDevViewModel

/** Entry activity for Developer. */
class MainActivity : MaActivity() {
    private val viewModel: MaDevViewModel by viewModels()

    override fun onCreateBeforeContent() {
        NetworkClient.init(this, TrustBundle.FIRST_PARTY)
    }

    @Composable
    override fun Content() {
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            Navigation(viewModel)
        }
    }
}
