package com.vayunmathur.watch

import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.watch.service.ConduitService
import com.vayunmathur.watch.service.MediaSessionBridge
import com.vayunmathur.watch.service.WatchFacesBridge

/** Entry activity: starts the conduit service, then shows link status. */
class MainActivity : MaActivity() {
    override fun onCreateBeforeContent() {
        ConduitService.start(this)
        MediaSessionBridge.start(this)
        WatchFacesBridge.start(this)
    }

    @Composable
    override fun Content() {
        Navigation()
    }
}
