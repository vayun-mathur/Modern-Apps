package com.vayunmathur.pdf

import android.content.Intent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.pdf.intents.LaunchIntentContract
import com.vayunmathur.pdf.platform.PdfSubstituteFonts
import com.vayunmathur.pdf.platform.PdfViewModel

/**
 * The single PDF host.
 *
 * External VIEW intents arrive as a [Route.Viewer] start destination after
 * validation in [LaunchIntentContract]; leaving that viewer finishes the host
 * because the caller owns the document task, while documents opened in-app
 * return to home. Intents that arrive while the host is running are re-routed
 * through [pendingRoute] instead of stacking a second activity.
 */
class MainActivity : MaActivity() {
    private val pdfViewModel: PdfViewModel by viewModels()

    private var initialRoute: Route = Route.Home
    private var pendingRoute by mutableStateOf<Route?>(null)
    private var startedWithIntent = false

    override fun onCreateBeforeContent() {
        PdfSubstituteFonts.init(this)
        val validatedUri = LaunchIntentContract.parse(this, intent)
        startedWithIntent = validatedUri != null
        initialRoute = validatedUri?.let { Route.Viewer(it.toString()) } ?: Route.Home
        if (LaunchIntentContract.hasRejectedViewUri(this, intent)) {
            AppMessages.show(getString(R.string.safe_pdf_error))
        }
    }

    @Composable
    override fun Content() {
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            Navigation(
                viewModel = pdfViewModel,
                initialRoute = initialRoute,
                externalRoute = pendingRoute,
                onExternalRouteConsumed = { pendingRoute = null },
                startedWithIntent = startedWithIntent,
                onFinish = { finish() },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val validatedUri = LaunchIntentContract.parse(this, intent)
        if (validatedUri != null) {
            startedWithIntent = true
            pendingRoute = Route.Viewer(validatedUri.toString())
        } else if (LaunchIntentContract.hasRejectedViewUri(this, intent)) {
            AppMessages.show(getString(R.string.safe_pdf_error))
        }
    }

    /** Helpers mapping launch intents to PDF routes. */
    companion object {
        /** The route an entry intent names; home is the default landing. */
        fun routeFor(intent: Intent?): Route = LaunchIntentContract.routeFor(intent)
    }
}
