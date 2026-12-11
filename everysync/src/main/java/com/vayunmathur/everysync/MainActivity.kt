package com.vayunmathur.everysync

import android.content.Intent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.vayunmathur.everysync.intents.EverySyncEntryIntents
import com.vayunmathur.everysync.platform.EverySyncViewModel
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.OfflineAware
import com.vayunmathur.library.xr.ui.SpatialAppHost

/** Entry activity that wires the EverySync UI and join-link handling. */
class MainActivity : MaActivity() {
    private val viewModel: EverySyncViewModel by viewModels()

    override fun onCreateBeforeContent() {
        // A join link (everysync://join/...) requests vault access, so fire the request and confirm on the snackbar.
        EverySyncEntryIntents.parseJoinLinkIntent(intent)?.let { handleJoinLink(it) }
    }

    @Composable
    override fun Content() {
        // Paint the theme background behind everything (incl. the status bar strip the
        // offline banner leaves transparent) so no white window background shows through
        // when offline. See issue #488.
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            OfflineAware {
                // XR: spatial panel on headsets, direct render everywhere else.
                SpatialAppHost {
                    Navigation(viewModel)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // singleTop: warm-start join links arrive here rather than through a fresh onCreate.
        setIntent(intent)
        EverySyncEntryIntents.parseJoinLinkIntent(intent)?.let { handleJoinLink(it) }
    }

    /** Fires a sealed join request to the owner and confirms with a snackbar message. */
    private fun handleJoinLink(link: EverySyncEntryIntents.JoinLinkRequest) {
        AppMessages.show(getString(R.string.join_request_sending))
        viewModel.vaults.requestToJoin(link.vaultId, link.ownerId, link.dataType) { ok ->
            AppMessages.show(
                getString(if (ok) R.string.join_request_sent else R.string.join_request_failed),
                duration = AppMessages.Duration.Long,
            )
        }
    }
}
