package com.vayunmathur.musichoarder

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.library.image.ImageLoader
import com.vayunmathur.library.image.fetchers.HttpImageFetcher
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.OfflineAware
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.musichoarder.intents.HoarderLaunchIntent
import com.vayunmathur.musichoarder.network.Networking
import com.vayunmathur.musichoarder.platform.HoarderAction
import com.vayunmathur.musichoarder.platform.HoarderViewModel

/** Entry activity hosting MA MusicHoarder. */
class MainActivity : MaActivity() {
    private val viewModel: HoarderViewModel by viewModels {
        HoarderViewModel.factory(application)
    }

    override fun onCreateBeforeContent() {
        // FIRST_PARTY includes Google Trust Services (GTS R1-R4) + ISRG X1/X2, covering all
        // YouTube Music, YouTube, googlevideo.com, googleusercontent.com, and ytimg.com hosts.
        NetworkClient.init(this, TrustBundle.FIRST_PARTY)
        ImageLoader.setDefault(
            ImageLoader
                .Builder(this)
                .remote { data, _ -> HttpImageFetcher.fetch(data, Networking::fetchImageBytes) }
                .build(),
        )
        when (val launch = HoarderLaunchIntent.fromIntent(intent)) {
            HoarderLaunchIntent.Default -> Unit
            is HoarderLaunchIntent.SharedUrls -> viewModel.dispatch(HoarderAction.PasteUrls(launch.rawText))
        }
    }

    @Composable
    override fun Content() {
        OfflineAware {
            SpatialAppHost {
                Navigation(viewModel)
            }
        }
    }
}
