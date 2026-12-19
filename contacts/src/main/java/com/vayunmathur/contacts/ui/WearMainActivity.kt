package com.vayunmathur.contacts.ui

import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.contacts.data.WearContactsStore
import com.vayunmathur.contacts.platform.WearDeviceCapabilities
import com.vayunmathur.contacts.platform.WearDeviceCapabilitiesProbe
import com.vayunmathur.contacts.sync.WearLinkBridge
import com.vayunmathur.contacts.sync.WearWatchStatePublisher
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.WearPermissionRequirement
import com.vayunmathur.library.wearlink.WearShellActivity
import kotlinx.coroutines.launch

/**
 * Wear Contacts entry: renders the locally synced copy (offline-capable) and
 * tracks conduit connection state reactively so capabilities stay live and an
 * empty watch requests a snapshot as soon as the conduit reaches Connected.
 * Entered only via the phone activity's watch routing (no launcher filter
 * of its own); on a phone it is never started.
 */
class WearMainActivity : WearShellActivity<WearRoute, WearContactsStore>(WearRoute.ContactList) {

    private var capabilities by mutableStateOf(WearDeviceCapabilities())

    override fun requiredPermissions(): List<WearPermissionRequirement> =
        if (packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
            listOf(WearPermissionRequirement.callPhone())
        } else {
            emptyList()
        }

    override fun createStore(): WearContactsStore {
        val created = WearLinkBridge.store(applicationContext)
        val node = WearLinkBridge.get(applicationContext)
        capabilities = WearDeviceCapabilitiesProbe.probeHandlers(this)
            .copy(phoneReachable = node.isConnected)
        lifecycleScope.launch {
            var wasConnected = false
            node.state.collect { linkState ->
                val connected = linkState is WearLinkState.Connected
                capabilities = capabilities.copy(phoneReachable = connected)
                if (connected && !wasConnected && created.snapshot.value.contacts.isEmpty()) {
                    WearWatchStatePublisher.requestSnapshot(applicationContext)
                }
                wasConnected = connected
            }
        }
        return created
    }

    @Composable
    override fun Screen(route: WearRoute, navigate: (WearRoute) -> Unit) {
        val snapshot by store.snapshot.collectAsState()
        WearContactsApp(snapshot, capabilities, route, navigate)
    }

    override fun onResume() {
        super.onResume()
        val connected = WearLinkBridge.isConnected(applicationContext)
        capabilities = WearDeviceCapabilitiesProbe.probeHandlers(this)
            .copy(phoneReachable = connected)
    }
}
