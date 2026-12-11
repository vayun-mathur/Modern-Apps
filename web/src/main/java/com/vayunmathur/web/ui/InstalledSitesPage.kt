package com.vayunmathur.web.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.web.R
import com.vayunmathur.web.Route
import com.vayunmathur.web.platform.PwaHelper
import com.vayunmathur.web.platform.WebViewModel
import com.vayunmathur.web.platform.removeInstalledSite

private const val TAG = "InstalledSitesPage"

/** Installed-sites host: collects PWAs and renders [InstalledSitesContent]. */
@Composable
fun InstalledSitesPage(
    viewModel: WebViewModel,
    backStack: NavBackStack<Route>,
) {
    val context = LocalContext.current
    val installed by viewModel.installedSites.collectAsStateWithLifecycle()
    val hasLoaded by viewModel.hasLoadedInstalledSites.collectAsStateWithLifecycle()
    InstalledSitesContent(
        installed = installed,
        hasLoaded = hasLoaded,
        onNavigateBack = { backStack.pop() },
        onOpenSite = { site ->
            val intent = PwaHelper.createPwaIntent(context, site.url, site.title)
            try {
                ExternalIntents.launch(context, intent, context.getString(R.string.open_failed))
            } catch (e: SecurityException) {
                Log.error(TAG, "open installed site refused", e)
                AppMessages.show(context.getString(R.string.open_failed))
            }
        },
        onRemoveSite = { site -> viewModel.removeInstalledSite(site.id) },
    )
}
