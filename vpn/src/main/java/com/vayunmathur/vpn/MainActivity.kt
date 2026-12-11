package com.vayunmathur.vpn

import android.content.Intent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.OfflineAware
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.vpn.data.ConnectionLogDao
import com.vayunmathur.vpn.data.VpnConfigDao
import com.vayunmathur.vpn.data.VpnDatabase
import com.vayunmathur.vpn.intents.VpnIntentContract
import com.vayunmathur.vpn.platform.VpnViewModel
import com.vayunmathur.vpn.platform.VpnViewModelFactory
import com.vayunmathur.vpn.ui.VpnLoadingScreen
import com.vayunmathur.vpn.ui.vpnTabs
import com.vayunmathur.vpn.util.VpnNative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Main Activity: a ma activity implementation for main activity. */
class MainActivity : MaActivity() {
    private lateinit var configDao: VpnConfigDao
    private lateinit var logDao: ConnectionLogDao
    private val vm: VpnViewModel by viewModels {
        VpnViewModelFactory(application, configDao, logDao)
    }
    private var ready by mutableStateOf(false)

    override fun onCreateBeforeContent() {
        // FIRST_PARTY: narrowest bundle; VPN tunnels use raw UDP WireGuard, not HTTP.
        NetworkClient.init(this, TrustBundle.FIRST_PARTY)

        lifecycleScope.launch(Dispatchers.IO) {
            if (VpnNative.isLoaded) {
                try {
                    VpnNative.init()
                } catch (expected: UnsatisfiedLinkError) {
                    Log.error(TAG, "VpnNative.init failed", expected)
                }
            }
            val db = VpnDatabase.get(this@MainActivity)
            configDao = db.vpnConfigDao()
            logDao = db.connectionLogDao()
            withContext(Dispatchers.Main) {
                ready = true
                handleIntent(intent)
            }
        }
    }

    @Composable
    override fun Content() {
        OfflineAware {
            // XR: spatial panel on headsets, direct render everywhere else.
            SpatialAppHost {
                if (ready) {
                    Navigation(vm)
                } else {
                    val loadingStack = remember { NavBackStack<Route>(arrayOf(Route.Loading)) }
                    TabbedPagerScaffold(
                        backStack = loadingStack,
                        tabs = vpnTabs(),
                        loadingRoute = Route.Loading,
                    ) {
                        VpnLoadingScreen()
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (ready) handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        when (val parsed = VpnIntentContract.parseLaunchIntent(this, intent)) {
            is VpnIntentContract.LaunchIntent.ImportConfig -> vm.importFromUri(this, parsed.uri)
            is VpnIntentContract.LaunchIntent.RejectedImport -> AppMessages.show(parsed.message)
            VpnIntentContract.LaunchIntent.OpenMain,
            VpnIntentContract.LaunchIntent.OpenSettings,
            -> Unit
        }
    }

    /** Shared constants for [MainActivity]. */
    companion object {
        private const val TAG = "MainActivity"
    }
}
