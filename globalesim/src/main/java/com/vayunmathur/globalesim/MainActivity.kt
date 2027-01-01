package com.vayunmathur.globalesim

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.globalesim.platform.EsimViewModel
import com.vayunmathur.library.ui.MaActivity

/** Main Activity: a ma activity implementation for main activity. */
class MainActivity : MaActivity() {
    override val hideOverlayWindows: Boolean = true
    override val hideRecentsScreenshot: Boolean = true

    private val viewModel: EsimViewModel by viewModels()

    override fun onResume() {
        super.onResume()
        viewModel.refreshActiveNetwork()
    }

    @Composable
    override fun Content() {
        Navigation(viewModel)
    }
}
