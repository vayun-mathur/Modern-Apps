package com.vayunmathur.parentalcontrols

import android.content.Context
import android.content.Intent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.parentalcontrols.intents.ParentalControlsIntentContract
import com.vayunmathur.parentalcontrols.platform.SupervisionViewModel

/**
 * The single Parental Controls host, launched from Settings (MAOS redirects
 * the platform supervision entry here - see the Settings patch in
 * vendor/modern-apps).
 *
 * Every former editor activity is an alias onto this host (see the
 * manifest): the Settings supervision rows for bedtime, app limits,
 * downtime, school time and the daily limit keep their own labels,
 * permissions, intent-filters and summary meta-data and point here, and
 * [routeFor] turns the arriving intent into the start destination (a gated
 * editor starts at its PIN gate, never at the editor). Intents that arrive
 * while the host is running are re-routed through [pendingRoute].
 * SetupActivity, PinGateActivity and the five lock activities stay
 * activities: they are system-facing surfaces with activity-result or
 * no-UI contracts outside this navigation graph.
 */
class MainActivity : MaActivity() {
    private val viewModel: SupervisionViewModel by viewModels()

    private var initialRoute: Route = Route.Dashboard
    private var pendingRoute by mutableStateOf<Route?>(null)

    override fun onCreateBeforeContent() {
        initialRoute = routeFor(intent)
    }

    @Composable
    override fun Content() {
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            Navigation(
                viewModel = viewModel,
                initialRoute = initialRoute,
                externalRoute = pendingRoute,
                onExternalRouteConsumed = { pendingRoute = null },
                onFinish = { finish() },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingRoute = routeFor(intent)
    }

    /** Intent actions and routing helpers for the Parental Controls host activity. */
    companion object {
        const val ACTION_DASHBOARD = ParentalControlsIntentContract.ACTION_DASHBOARD
        const val ACTION_BEDTIME = ParentalControlsIntentContract.ACTION_BEDTIME
        const val ACTION_APP_LIMITS = ParentalControlsIntentContract.ACTION_APP_LIMITS
        const val ACTION_DOWNTIME = ParentalControlsIntentContract.ACTION_DOWNTIME
        const val ACTION_SCHOOL_TIME = ParentalControlsIntentContract.ACTION_SCHOOL_TIME
        const val ACTION_DAILY_LIMIT = ParentalControlsIntentContract.ACTION_DAILY_LIMIT

        /** An explicit intent to the host at the PIN-setup destination. */
        fun pinSetupIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(ParentalControlsIntentContract.EXTRA_PIN_SETUP, true)

        /** The validated route an entry intent names; the dashboard is the default landing. */
        fun routeFor(intent: Intent?): Route = ParentalControlsIntentContract.parseHostIntent(intent)
    }
}
