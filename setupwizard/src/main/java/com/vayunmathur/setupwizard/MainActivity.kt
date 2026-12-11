package com.vayunmathur.setupwizard

import android.content.Intent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.setupwizard.intents.SetupLaunchIntent
import com.vayunmathur.setupwizard.platform.SetupViewModel

/**
 * The whole wizard.
 *
 * One Activity rather than the nine the upstream app used, because the platform only resolves
 * one of them: this is the HOME activity at priority 999 that wins while the device is
 * unprovisioned, and the other eight were reachable only from it. The steps are destinations
 * in [Navigation] now.
 */
class MainActivity : MaActivity() {
    private val viewModel: SetupViewModel by viewModels()
    private var showWizard by mutableStateOf(true)

    override fun onCreateBeforeContent() {
        SetupLaunchIntent.parse(intent)
        bailIfSetupComplete()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        SetupLaunchIntent.parse(intent)
        bailIfSetupComplete()
    }

    private fun bailIfSetupComplete() {
        // HOME resolution does not stop pointing here the moment setup is done - the package is
        // disabled for that, and until it is, or if it is ever re-enabled, launching lands
        // back on step one. Bail straight to completion instead of running the flow again.
        if (viewModel.shouldBailCompletedSetup()) {
            viewModel.finishSetup(this, disableOemUnlocking = false)
            showWizard = false
        }
    }

    @Composable
    override fun Content() {
        // XR: spatial panel on headsets, direct render everywhere else.
        if (showWizard) {
            SpatialAppHost {
                Navigation(viewModel)
            }
        } else {
            Box(Modifier.fillMaxSize())
        }
    }
}
