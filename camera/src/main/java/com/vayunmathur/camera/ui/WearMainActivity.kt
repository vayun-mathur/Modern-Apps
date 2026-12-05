package com.vayunmathur.camera.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.camera.data.WearCameraStore
import com.vayunmathur.camera.domain.WearWatchScreen
import com.vayunmathur.camera.domain.wearWatchScreen
import com.vayunmathur.camera.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.WearShellActivity

/**
 * Camera watch companion entry: while the phone Camera app is not open
 * the watch shows a single "Open in phone" button; once the phone app is
 * open it shows only the live viewfinder streamed from the phone camera
 * plus one mode-themed capture button. The watch has no camera of its
 * own. Screen changes travel through [WearRoute], driven by the mirrored
 * `phoneOpen` state (see `wearWatchScreen`).
 */
class WearMainActivity : WearShellActivity<WearRoute, WearCameraStore>(WearRoute.OpenOnPhone) {
    // No Bluetooth prompt here: the Watch app owns the conduit link
    // and its permission. With the Watch app absent the bridge stays
    // NotInstalled/Unavailable and the watch keeps its open-on-phone
    // button; the watch camera remote never opens a local camera.
    override fun createStore() = WearCameraStore.get().also { WearLinkBridge.get(this) }

    @Composable
    override fun Screen(
        route: WearRoute,
        navigate: (WearRoute) -> Unit,
    ) {
        val connected by store.linkConnected.collectAsState()
        val state by store.state.collectAsState()
        val target =
            when (wearWatchScreen(connected, state)) {
                WearWatchScreen.OpenOnPhone -> WearRoute.OpenOnPhone
                WearWatchScreen.Viewfinder -> WearRoute.Viewfinder
            }
        LaunchedEffect(target) {
            if (target != route) navigate(target)
        }
        when (route) {
            WearRoute.OpenOnPhone -> WearOpenOnPhoneScreen()
            WearRoute.Viewfinder -> WearViewfinderScreen(store = store)
        }
    }
}
