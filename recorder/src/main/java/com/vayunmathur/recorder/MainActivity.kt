package com.vayunmathur.recorder

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.recorder.data.RecorderRepository
import com.vayunmathur.recorder.platform.RecorderViewModel
import com.vayunmathur.recorder.platform.RecorderViewModelFactory

/** Entry activity hosting the recordings list and playback navigation. */
class MainActivity : MaActivity() {
    private val viewModel: RecorderViewModel by viewModels {
        RecorderViewModelFactory(application, RecorderRepository.get(application))
    }

    @Composable
    override fun Content() {
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            Navigation(viewModel)
        }
    }
}
