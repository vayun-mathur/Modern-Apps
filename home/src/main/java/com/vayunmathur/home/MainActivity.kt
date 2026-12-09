package com.vayunmathur.home

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.home.platform.FormFactor
import com.vayunmathur.home.platform.HomeRole
import com.vayunmathur.home.platform.HomeViewModel
import com.vayunmathur.home.platform.HomeViewModelFactory
import com.vayunmathur.home.platform.HubController
import com.vayunmathur.home.service.HubService
import com.vayunmathur.home.ui.HomeTvTheme
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost

/**
 * Sole launcher entry of the single Home APK.
 *
 * On a TV (UiMode TV / leanback, see FormFactor) this is the hub: opening
 * the app starts HubService, which advertises and serves phones beyond
 * this activity's lifetime. On a phone it is the client: it discovers the
 * TV hub on the LAN and controls it. Neither role initialises the other's
 * stack beyond the shared navigation shell.
 */
class MainActivity : MaActivity() {
    override val edgeToEdge: Boolean get() = !isTvRole

    private var isTvRole: Boolean = false

    private val viewModel: HomeViewModel by viewModels { HomeViewModelFactory(application) }

    override fun onCreateBeforeContent() {
        isTvRole = FormFactor.role(this) == HomeRole.TV_HUB
        if (isTvRole) {
            HubService.start(this)
            HubController.get(this).start()
        }
    }

    @Composable
    override fun AppTheme(content: @Composable () -> Unit) {
        if (isTvRole) {
            HomeTvTheme(content = content)
        } else {
            super.AppTheme(content)
        }
    }

    @Composable
    override fun Content() {
        if (isTvRole) {
            // TV hub UI stays untouched: on XR the app is the phone
            // controller, never the hub, so the TV path is not wrapped.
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
