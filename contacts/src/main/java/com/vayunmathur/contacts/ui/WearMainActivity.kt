package com.vayunmathur.contacts.ui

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
import com.vayunmathur.library.wearlink.WearShellActivity
import kotlinx.coroutines.launch

/**
 * Wear Contacts entry: renders the locally synced copy (offline-capable) and,
 * on an empty first launch, asks the phone to republish its snapshot.
 * Entered only via the phone activity's watch routing (no launcher filter
 * of its own); on a phone it is never started.
 */
class WearMainActivity : WearShellActivity<WearRoute, WearContactsStore>(WearRoute.ContactList) {

    private var capabilities by mutableStateOf(WearDeviceCapabilities())

    override fun createStore(): WearContactsStore {
        val created = WearLinkBridge.store(applicationContext)
        WearLinkBridge.get(applicationContext)
        capabilities = WearDeviceCapabilitiesProbe.probeHandlers(this)
        lifecycleScope.launch {
            capabilities = WearDeviceCapabilitiesProbe.probe(this@WearMainActivity)
            if (created.snapshot.value.contacts.isEmpty()) {
                WearWatchStatePublisher.requestSnapshot(applicationContext)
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
        runCatching { store.reload() }
        capabilities = WearDeviceCapabilitiesProbe.probeHandlers(this)
        lifecycleScope.launch {
            capabilities = WearDeviceCapabilitiesProbe.probe(this@WearMainActivity)
        }
    }
}
