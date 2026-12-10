
package com.vayunmathur.wallet

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.wallet.platform.WalletViewModel

/** Entry activity: launcher plus .pkpass VIEW/SEND import intents. */
class MainActivity : MaActivity() {
    private val viewModel: WalletViewModel by viewModels()
    private var restoredFromState = false

    override fun onCreate(savedInstanceState: Bundle?) {
        restoredFromState = savedInstanceState != null
        super.onCreate(savedInstanceState)
    }

    override fun onCreateBeforeContent() {
        if (!restoredFromState) handleIntent(intent)
    }

    @Composable
    override fun Content() {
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
        val uris = mutableListOf<Uri>()
        intent.data?.let(uris::add)
        @Suppress("DEPRECATION")
        (intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let(uris::add)
        if (uris.isNotEmpty()) viewModel.requestImport(uris)
    }
}
