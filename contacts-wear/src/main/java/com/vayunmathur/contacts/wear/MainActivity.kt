package com.vayunmathur.contacts.wear

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.contacts.wear.data.WearContactsStore
import com.vayunmathur.contacts.wear.platform.WearDeviceCapabilities
import com.vayunmathur.contacts.wear.platform.WearDeviceCapabilitiesProbe
import com.vayunmathur.contacts.wear.sync.WearWatchStatePublisher
import com.vayunmathur.contacts.wear.ui.WearContactsApp
import com.vayunmathur.library.wearlink.WearShellActivity
import kotlinx.coroutines.launch

/**
 * Wear Contacts entry: renders the locally synced copy (offline-capable) and,
 * on an empty first launch, asks the phone to republish its snapshot.
 */
class MainActivity : WearShellActivity<Unit, WearContactsStore>(Unit) {

    private var capabilities by mutableStateOf(WearDeviceCapabilities())

    override fun createStore(): WearContactsStore {
        val created = com.vayunmathur.contacts.wear.sync.WearLinkBridge.store(applicationContext)
        com.vayunmathur.contacts.wear.sync.WearLinkBridge.get(applicationContext)
        capabilities = WearDeviceCapabilitiesProbe.probeHandlers(this)
        lifecycleScope.launch {
            capabilities = WearDeviceCapabilitiesProbe.probe(this@MainActivity)
            if (created.snapshot.value.contacts.isEmpty()) {
                WearWatchStatePublisher.requestSnapshot(applicationContext)
            }
        }
        return created
    }

    @Composable
    override fun Screen(route: Unit, navigate: (Unit) -> Unit) {
        val snapshot by store.snapshot.collectAsState()
        WearContactsApp(snapshot, capabilities)
    }

    override fun onResume() {
        super.onResume()
        if (::store.isInitialized) store.reload()
        capabilities = WearDeviceCapabilitiesProbe.probeHandlers(this)
        lifecycleScope.launch {
            capabilities = WearDeviceCapabilitiesProbe.probe(this@MainActivity)
        }
    }
}
