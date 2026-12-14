package com.vayunmathur.screentime

import android.content.Intent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.screentime.intents.ScreenTimeEntryIntent
import com.vayunmathur.screentime.platform.ScreenTimeViewModel

/**
 * The single Screen Time host, reached from Settings and (on ordinary installs)
 * from the launcher alias that [ScreenTimeApplication] hides on MAOS.
 *
 * Every former activity entry point is an alias onto this host (see the
 * manifest): the Settings homepage rows for the dashboard and Wind Down and
 * the per-app details action all resolve here, and [routeFor] turns the
 * arriving intent into the start destination. Intents that arrive while the
 * host is already running are re-routed through [pendingRoute] instead of
 * stacking a second activity. FrictionActivity stays a separate activity:
 * it is a system-triggered surface shown over the app being opened.
 */
class MainActivity : MaActivity() {
    private val viewModel: ScreenTimeViewModel by viewModels()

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
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingRoute = routeFor(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.onDashboardResume()
    }

    /** Intent actions and extras for launching [MainActivity] screens. */
    companion object {
        const val EXTRA_DETAILS_PACKAGE = ScreenTimeEntryIntent.EXTRA_DETAILS_PACKAGE

        const val ACTION_DASHBOARD = ScreenTimeEntryIntent.ACTION_DASHBOARD
        const val ACTION_APP_DETAILS = ScreenTimeEntryIntent.ACTION_APP_DETAILS
        const val ACTION_BEDTIME_SETTINGS = ScreenTimeEntryIntent.ACTION_BEDTIME_SETTINGS
        const val ACTION_SHOW_SUSPENDED_APP_DETAILS =
            ScreenTimeEntryIntent.ACTION_SHOW_SUSPENDED_APP_DETAILS

        /** The route an entry intent names; the dashboard is the default landing. */
        fun routeFor(intent: Intent?): Route = ScreenTimeEntryIntent.parse(intent)
    }
}
