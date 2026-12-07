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
        Navigation(viewModel = viewModel, isTv = isTvRole)
    }
}
