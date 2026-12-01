package com.vayunmathur.watch

import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.watch.service.ConduitService

/** Entry activity: starts the conduit service, then shows link status. */
class MainActivity : MaActivity() {
    override fun onCreateBeforeContent() {
        ConduitService.start(this)
    }

    @Composable
    override fun Content() {
        Navigation()
    }
}
