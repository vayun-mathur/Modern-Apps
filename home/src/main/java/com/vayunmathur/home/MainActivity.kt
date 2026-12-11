package com.vayunmathur.home

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.home.platform.FormFactor
import com.vayunmathur.home.platform.HomeViewModel
import com.vayunmathur.home.platform.HomeViewModelFactory
import com.vayunmathur.home.ui.HomeTvTheme
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost

/**
 * Sole launcher entry of the Home client APK.
 *
 * Both phones and TVs run as clients of the dedicated Wi-Fi Matter hub:
 * [FormFactor] picks only the UI presentation (touch phone layout vs D-pad TV
 * layout), while [HomeViewModel] drives hub discovery, connection, and control
 * identically on both.
 */
class MainActivity : MaActivity() {
    override val edgeToEdge: Boolean get() = !isTv

    private var isTv: Boolean = false

    private val viewModel: HomeViewModel by viewModels { HomeViewModelFactory(application) }

    override fun onCreateBeforeContent() {
        isTv = FormFactor.isTv(this)
    }

    override fun onStart() {
        super.onStart()
        viewModel.setDiscoveryActive(true)
    }

    override fun onStop() {
        if (!isChangingConfigurations) {
            viewModel.setDiscoveryActive(false)
        }
        super.onStop()
    }

    @Composable
    override fun AppTheme(content: @Composable () -> Unit) {
        if (isTv) {
            HomeTvTheme(content = content)
        } else {
            super.AppTheme(content)
        }
    }

    @Composable
    override fun Content() {
        if (isTv) {
            Navigation(viewModel = viewModel, isTv = true)
        } else {
            // XR: phone controller as a spatial panel on headsets,
            // direct render everywhere else.
            SpatialAppHost {
                Navigation(viewModel = viewModel, isTv = false)
            }
        }
    }
}
