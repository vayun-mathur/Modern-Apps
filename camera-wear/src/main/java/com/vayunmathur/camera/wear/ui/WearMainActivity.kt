package com.vayunmathur.camera.wear.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.camera.wear.data.WearCameraStore
import com.vayunmathur.camera.wear.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.WearShellActivity

/**
 * Camera watch companion entry: a live viewfinder streamed from the phone
 * camera plus remote controls executed on the phone. The watch has no
 * camera of its own — with no phone nearby it says so, honestly.
 */
class WearMainActivity : WearShellActivity<WearRoute, WearCameraStore>(WearRoute.Viewfinder) {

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
