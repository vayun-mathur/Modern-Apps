package com.vayunmathur.web.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.web.Route
import com.vayunmathur.web.platform.PwaHelper
import com.vayunmathur.web.platform.WebViewModel
import com.vayunmathur.web.platform.removeInstalledSite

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
            try {
                val intent = PwaHelper.createPwaIntent(context, site.url, site.title)
                context.startActivity(intent)
            } catch (_: Exception) {}
        },
        onRemoveSite = { site -> viewModel.removeInstalledSite(site.id) },
    )
}
