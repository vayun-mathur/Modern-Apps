
package com.vayunmathur.wallet

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import com.vayunmathur.wallet.platform.FormFactor
import com.vayunmathur.wallet.platform.WalletViewModel
import com.vayunmathur.wallet.sync.WearWalletSync
import com.vayunmathur.wallet.ui.WearMainActivity

/** Entry activity: launcher plus .pkpass VIEW/SEND import intents. */
class MainActivity : MaActivity() {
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
        intent ?: return
        val entityId = intent.getStringExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID)?.trim().orEmpty()
        if (entityId.isNotEmpty()) {
            viewModel.requestOpenPass(entityId)
            return
        }
        val uris = mutableListOf<Uri>()
        intent.data?.let(uris::add)
        @Suppress("DEPRECATION")
        (intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let(uris::add)
        if (uris.isNotEmpty()) viewModel.requestImport(uris)
    }
}
