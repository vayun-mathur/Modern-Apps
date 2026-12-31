package com.vayunmathur.appstore.platform

import androidx.lifecycle.viewModelScope
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.UnifiedApp
import kotlinx.coroutines.launch

// ---- Detail ----
// Moved from AppStoreViewModel.kt (FileLength split); behaviour identical apart
// from the route-driven entry point below.

/**
 * Load the detail page for [packageName] — the argument of `Route.Detail`.
 *
 * The route, not a ViewModel selection, decides which app is on screen: the
 * Detail entry calls this with its own argument, so a restored back stack
 * shows the app its entry names instead of whatever a stale flow last held.
 * The previous listing is dropped synchronously, before the fetch starts, so
 * a new destination never renders the app the last one loaded.
 *
 * Resolution order: the catalogue row wins whenever there is one, even for a
 * package Play also lists. It is the row an install would actually use — it
 * carries the signer and hash an authenticated index published — so showing
 * the Play listing here would describe a download this store is not going to
 * make. Next, any already-known in-memory Play listing or installed app label
 * preserves the real display name while Play is asked; an unknown package
 * (e.g. a `market://` link) settles as a Play shell named by its full package
 * ID rather than truncating to its last segment.
 */
fun AppStoreViewModel.loadDetail(packageName: String) {
    detailJob?.cancel()
    detailAppFlow.value = null
    isLoadingDetailsFlow.value = true
    detailJob =
        viewModelScope.launch {
            try {
                val enabled = settings.readEnabledSources()
                val cached =
                    catalog.byPackage(packageName)?.takeIf { app ->
                        app.source != AppSource.WATCH_FACES ||
                            com.vayunmathur.appstore.data.WatchFaces.visible(
                                enabled,
                                wearSync.watchConnected.value,
                            )
                    }
                if (cached != null) {
                    detailAppFlow.value = cached
                    return@launch
                }
                // Play listings from a cluster are shells: no description, no
                // screenshots, no version code. Reuse any already-known listing or
                // installed display name before falling back to the full package ID.
                val knownListing = findKnownListing(packageName)
                val fallbackName =
                    installedRepo.apps.value
                        .find { it.packageName == packageName }
                        ?.name
                        ?.takeIf { it.isNotBlank() }
                        ?: packageName
                detailAppFlow.value = knownListing ?: UnifiedApp(
                    packageName = packageName,
                    source = AppSource.PLAYSTORE,
                    name = fallbackName,
                )
                if (AppSource.PLAYSTORE in enabled) {
                    val details = play.details(packageName)
                    if (details != null) detailAppFlow.value = details
                }
            } finally {
                isLoadingDetailsFlow.value = false
            }
        }
}

private fun AppStoreViewModel.findKnownListing(packageName: String): UnifiedApp? =
    playUpdatesFlow.value.find { it.packageName == packageName }
        ?: searchResultsFlow.value.find { it.packageName == packageName }
        ?: playFullClustersFlow.value.values
            .asSequence()
            .flatten()
            .find { it.packageName == packageName }
