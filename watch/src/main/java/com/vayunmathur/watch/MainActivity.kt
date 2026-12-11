package com.vayunmathur.watch

import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.wearlink.WearLinkPermissions
import com.vayunmathur.library.wearlink.conduit.ConduitRuntime
import com.vayunmathur.watch.service.ConduitService
import com.vayunmathur.watch.service.MediaSessionBridge
import com.vayunmathur.watch.service.WatchFacesBridge
import com.vayunmathur.watch.service.shouldStartConduitOnResume

/** Entry activity: starts the conduit service, then shows link status. */
class MainActivity : MaActivity() {
    override fun onCreateBeforeContent() {
        ConduitService.start(this)
        MediaSessionBridge.start(this)
        WatchFacesBridge.start(this)
    }

    override fun onResume() {
        super.onResume()
        if (shouldStartConduitOnResume(WearLinkPermissions.isGranted(this), ConduitRuntime.state.value.linkState)) {
            ConduitService.start(this)
        }
        MediaSessionBridge.start(this)
        WatchFacesBridge.start(this)
    }

    @Composable
    override fun Content() {
        Navigation()
    }
}
