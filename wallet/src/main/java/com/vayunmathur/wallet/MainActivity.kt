package com.vayunmathur.wallet

import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.wallet.intents.LaunchIntentContract
import com.vayunmathur.wallet.intents.LaunchIntentRequest
import com.vayunmathur.wallet.network.Networking
import com.vayunmathur.wallet.platform.FormFactor
import com.vayunmathur.wallet.platform.WalletViewModel
import com.vayunmathur.wallet.sync.WearWalletSync
import com.vayunmathur.wallet.ui.WearMainActivity

/** Entry activity: launcher plus validated .pkpass VIEW/SEND import intents. */
class MainActivity : MaActivity() {
    override val hideOverlayWindows: Boolean = true
    override val hideRecentsScreenshot: Boolean = true

    private val viewModel: WalletViewModel by viewModels()
    private var restoredFromState = false
    private var routedToWear = false

    override fun onCreate(savedInstanceState: Bundle?) {
        routedToWear = FormFactor.isWatch(this)
        restoredFromState = savedInstanceState != null
        super.onCreate(savedInstanceState)
        if (routedToWear) {
            startActivity(Intent(this, WearMainActivity::class.java))
            finish()
        }
    }

    override fun onCreateBeforeContent() {
        if (routedToWear) return
        Networking.init(applicationContext)
        WearWalletSync.get(applicationContext).start()
        if (!restoredFromState) handleIntent(intent)
    }

    @Composable
    override fun Content() {
        if (routedToWear) return
        SpatialAppHost {
            Navigation(viewModel)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        when (val request = LaunchIntentContract.parse(applicationContext, intent)) {
            LaunchIntentRequest.None -> Unit
            is LaunchIntentRequest.OpenPass -> viewModel.requestOpenPass(request.passId)
            is LaunchIntentRequest.ImportUris -> viewModel.requestImport(request.uris)
        }
    }
}
