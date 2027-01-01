package com.vayunmathur.podcasts

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.library.image.ImageLoader
import com.vayunmathur.library.image.fetchers.HttpImageFetcher
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.OfflineAware
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.podcasts.network.Networking
import com.vayunmathur.podcasts.platform.PodcastsViewModel

/** Entry activity hosting MA Podcasts (Podcasts & Audiobooks). */
class MainActivity : MaActivity() {
    private val viewModel: PodcastsViewModel by viewModels {
        PodcastsViewModel.factory(application)
    }

    override fun onCreateBeforeContent() {
        ImageLoader.setDefault(
            ImageLoader
                .Builder(this)
                .remote { data, _ -> HttpImageFetcher.fetch(data, Networking::fetchImageBytes) }
                .build(),
        )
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
