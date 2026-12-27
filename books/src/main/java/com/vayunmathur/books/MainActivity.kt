package com.vayunmathur.books

import android.content.Intent
import android.net.Uri
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vayunmathur.books.intents.LaunchIntentContract
import com.vayunmathur.books.platform.BooksViewModel
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.xr.ui.SpatialAppHost

/**
 * Single entry activity for MA Books.
 *
 * Validates external `ACTION_VIEW` intents for `.epub` and `.cbz` files via [LaunchIntentContract]
 * and hands valid URIs to [Navigation] to import and open immediately.
 */
class MainActivity : MaActivity() {
    private val viewModel: BooksViewModel by viewModels()
    private var pendingImportUri by mutableStateOf<Uri?>(null)

    override fun onCreateBeforeContent() {
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    @Composable
    override fun Content() {
        SpatialAppHost {
            Navigation(
                viewModel = viewModel,
                externalImportUri = pendingImportUri,
                onExternalImportConsumed = { pendingImportUri = null },
            )
        }
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        val validated = LaunchIntentContract.parse(this, incoming)
        if (validated != null) {
            pendingImportUri = validated
        } else if (LaunchIntentContract.hasRejectedViewUri(this, incoming)) {
            AppMessages.show(getString(R.string.error_invalid_intent_uri))
        }
    }
}
