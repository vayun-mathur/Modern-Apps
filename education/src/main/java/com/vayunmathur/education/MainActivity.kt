package com.vayunmathur.education

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.vayunmathur.education.platform.EducationViewModel
import com.vayunmathur.education.platform.EducationViewModelFactory
import com.vayunmathur.education.platform.LocalNarrator
import com.vayunmathur.education.platform.rememberNarrator
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost

/**
 * Entry activity for Education: hosts navigation immediately (starting on
 * [Route.Loading] while [EducationViewModel] loads content packs, seeds the
 * single learner if missing, and opens Room off the main thread) with the
 * narrator provided.
 */
class MainActivity : MaActivity() {
    private val viewModel: EducationViewModel by viewModels {
        EducationViewModelFactory(application)
    }

    @Composable
    override fun Content() {
        CompositionLocalProvider(LocalNarrator provides rememberNarrator()) {
            // XR: spatial panel on headsets, direct render everywhere else.
            SpatialAppHost {
                Navigation(viewModel)
            }
        }
    }
}
