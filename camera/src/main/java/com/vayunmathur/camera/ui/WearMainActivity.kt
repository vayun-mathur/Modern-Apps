package com.vayunmathur.camera.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.camera.data.WearCameraStore
import com.vayunmathur.camera.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.WearShellActivity

/**
 * Camera watch companion entry: a live viewfinder streamed from the phone
 * camera plus remote controls executed on the phone. The watch has no
 * camera of its own — with no phone nearby it says so, honestly.
 */
class WearMainActivity : WearShellActivity<WearRoute, WearCameraStore>(WearRoute.Viewfinder) {

    // No Bluetooth prompt here: the Watch app owns the conduit link
    // and its permission. With the Watch app absent the bridge stays
    // NotInstalled/Unavailable and the remote shows its no-phone state;
    // the watch camera remote never opens a local camera.
    override fun createStore() = WearCameraStore.get().also { WearLinkBridge.get(this) }

    @Composable
    override fun Screen(route: WearRoute, navigate: (WearRoute) -> Unit) {
        when (route) {
            WearRoute.Viewfinder -> WearViewfinderScreen(
                store = store,
                onOpenControls = { navigate(WearRoute.Controls) },
                onOpenLastCapture = { navigate(WearRoute.LastCapture) },
            )
            WearRoute.Controls -> WearControlsScreen(
                store = store,
                onBack = { navigate(WearRoute.Viewfinder) },
            )
            WearRoute.LastCapture -> WearLastCaptureScreen(
                store = store,
                onBack = { navigate(WearRoute.Viewfinder) },
            )
        }
    }
}
