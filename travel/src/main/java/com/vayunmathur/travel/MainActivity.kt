package com.vayunmathur.travel

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.library.image.ImageLoader
import com.vayunmathur.library.image.fetchers.HttpImageFetcher
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.OfflineAware
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.travel.data.TravelRepository
import com.vayunmathur.travel.platform.TravelViewModel
import com.vayunmathur.travel.platform.TravelViewModelFactory
import com.vayunmathur.travel.platform.pendingTripIds
import com.vayunmathur.travel.platform.pollTrip
import com.vayunmathur.travel.ui.TravelLoadingScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Main Activity: a ma activity implementation for main activity. */
class MainActivity : MaActivity() {
    override val hideOverlayWindows: Boolean = true
    override val hideRecentsScreenshot: Boolean = true

    private lateinit var repository: TravelRepository

    private val viewModel: TravelViewModel by viewModels {
        TravelViewModelFactory(application, repository)
    }
    private var ready by mutableStateOf(false)

    override fun onCreateBeforeContent() {
        // Hardened trust: api.maproj.org + data.maproj.org (Cloudflare) and
        // api.stripe.com (DigiCert Global Root G2) are covered by STANDARD.
        NetworkClient.init(this, TrustBundle.STANDARD)
        // Destination and stay photos load over HTTP(S) through the shared image
        // pipeline; the fetch function is built here from NetworkClient so no
        // library-to-library edge is needed (#884).
        ImageLoader.setDefault(
            ImageLoader
                .Builder(this)
                .remote { data, _ -> HttpImageFetcher.fetch(data, NetworkClient::getBytes) }
                .build(),
        )

        lifecycleScope.launch {
            repository = withContext(Dispatchers.IO) { TravelRepository.get(this@MainActivity) }
            ready = true
            val vm = viewModel
            val pending = withContext(Dispatchers.IO) { vm.pendingTripIds() }
            pending.forEach { vm.pollTrip(it) }
        }
    }

    override fun onResume() {
        super.onResume()
        // Resume polling any trip that is still awaiting payment / processing.
        if (!::repository.isInitialized) return
        lifecycleScope.launch {
            // Reading the pending trip ids touches Room, so keep that off Main;
            // polling only touches ViewModel state and launches its own scope, so it stays on Main.
            val ids = withContext(Dispatchers.IO) { viewModel.pendingTripIds() }
            ids.forEach { viewModel.pollTrip(it) }
        }
    }

    @Composable
    override fun Content() {
        // Trips stored in Room stay readable offline; the banner explains
        // why search/booking writes are gated while offline.
        OfflineAware {
            // XR: spatial panel on headsets, direct render everywhere else.
            SpatialAppHost {
                if (ready) Navigation(viewModel) else TravelLoadingScreen()
            }
        }
    }
}
