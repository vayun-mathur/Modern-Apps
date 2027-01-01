package com.vayunmathur.appstore.platform

import android.content.Context
import androidx.lifecycle.viewModelScope
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.AppProvider
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.FilteredPackageEntry
import com.vayunmathur.appstore.data.FilteredReason
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.WatchFaces
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.launch

// ---- Detail ----
// Moved from AppStoreViewModel.kt (FileLength split); behaviour identical apart
// from the route-driven entry point and deep-link filter-reason lookup below.

/**
 * Format the human-readable snackbar explaining why [entry] is hidden from our
 * pre-filtered F-Droid or IzzyOnDroid mirror.
 */
internal fun formatFilteredReasonMessage(
    context: Context,
    entry: FilteredPackageEntry,
    fallbackName: String? = null,
): String {
    val appName =
        entry.name?.takeIf { it.isNotBlank() }
            ?: fallbackName?.takeIf { it.isNotBlank() }
            ?: entry.packageName
    val repoName =
        when (entry.source) {
            AppSource.IZZY -> context.getString(R.string.source_chip_izzy)
            else -> context.getString(R.string.source_chip_fdroid)
        }
    val targetSdk = entry.targetSdk ?: (AppProvider.MIN_TARGET_SDK - 1)
    return when (entry.reason) {
        FilteredReason.NOT_REPRODUCIBLE ->
            context.getString(R.string.filtered_reason_not_reproducible, appName, repoName)
        FilteredReason.TARGET_SDK ->
            context.getString(R.string.filtered_reason_target_sdk, appName, repoName, targetSdk)
        FilteredReason.NOT_REPRODUCIBLE_AND_TARGET_SDK ->
            context.getString(
                R.string.filtered_reason_not_reproducible_and_target_sdk,
                appName,
                repoName,
                targetSdk,
            )
        FilteredReason.UNSUPPORTED_ABI ->
            context.getString(R.string.filtered_reason_unsupported_abi, appName, repoName)
    }
}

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
 * make. When [fromDeepLink] is true and the link came from F-Droid or
 * IzzyOnDroid (or the app is absent from every enabled catalogue), the mirror's
 * `filtered.json` sidecar is consulted so a snackbar explains why the package
 * was filtered out — and missing filtered-only deep links pop via
 * [onFilteredMissing] instead of stranding the user on an empty shell.
 */
fun AppStoreViewModel.loadDetail(
    packageName: String,
    fromDeepLink: Boolean = false,
    deepLinkSource: String? = null,
    onFilteredMissing: (() -> Unit)? = null,
) {
    detailJob?.cancel()
    detailAppFlow.value = null
    isLoadingDetailsFlow.value = true
    val originRepo = parseDeepLinkOrigin(deepLinkSource)
    detailJob =
        viewModelScope.launch {
            try {
                val enabled = settings.readEnabledSources()
                val cached = findVisibleCachedApp(packageName, enabled)
                if (cached != null) {
                    detailAppFlow.value = cached
                    if (fromDeepLink) {
                        notifyIfHiddenFromOrigin(packageName, cached.source, originRepo, cached.name)
                    }
                    return@launch
                }
                resolveUncachedDetail(
                    packageName = packageName,
                    enabled = enabled,
                    fromDeepLink = fromDeepLink,
                    originRepo = originRepo,
                    onFilteredMissing = onFilteredMissing,
                )
            } finally {
                isLoadingDetailsFlow.value = false
            }
        }
}

private suspend fun AppStoreViewModel.findVisibleCachedApp(
    packageName: String,
    enabled: Set<AppSource>,
): UnifiedApp? =
    catalog.byPackage(packageName)?.takeIf { app ->
        app.source != AppSource.WATCH_FACES ||
            WatchFaces.visible(enabled, wearSync.watchConnected.value)
    }

private suspend fun AppStoreViewModel.resolveUncachedDetail(
    packageName: String,
    enabled: Set<AppSource>,
    fromDeepLink: Boolean,
    originRepo: AppSource?,
    onFilteredMissing: (() -> Unit)?,
) {
    val knownListing = findKnownListing(packageName)
    val installedName =
        installedRepo.apps.value
            .find { it.packageName == packageName }
            ?.name
            ?.takeIf { it.isNotBlank() }
    val fallbackName = installedName ?: packageName
    if (knownListing != null) {
        detailAppFlow.value = knownListing
        if (AppSource.PROPRIETARY in enabled) {
            play.details(packageName)?.let { detailAppFlow.value = it }
        }
        if (fromDeepLink) {
            val resolved = detailAppFlow.value ?: knownListing
            notifyIfHiddenFromOrigin(packageName, resolved.source, originRepo, resolved.name)
        }
        return
    }
    if (!fromDeepLink) {
        detailAppFlow.value =
            UnifiedApp(packageName, AppSource.PROPRIETARY, fallbackName, isExpandedProprietary = true)
        if (AppSource.PROPRIETARY in enabled) {
            play.details(packageName)?.let { detailAppFlow.value = it }
        }
        return
    }
    val playDetails = if (AppSource.PROPRIETARY in enabled) play.details(packageName) else null
    if (playDetails != null) {
        detailAppFlow.value = playDetails
        notifyIfHiddenFromOrigin(packageName, playDetails.source, originRepo, playDetails.name)
        return
    }
    val filtered = filteredRepoLookup.lookup(packageName, preferredSource = originRepo)
    if (filtered != null) {
        AppMessages.show(
            text = formatFilteredReasonMessage(context, filtered, fallbackName = installedName),
            duration = AppMessages.Duration.Long,
        )
        onFilteredMissing?.invoke()
        return
    }
    detailAppFlow.value =
        UnifiedApp(packageName, AppSource.PROPRIETARY, fallbackName, isExpandedProprietary = true)
}

private suspend fun AppStoreViewModel.notifyIfHiddenFromOrigin(
    packageName: String,
    resolvedSource: AppSource,
    originRepo: AppSource?,
    displayName: String?,
) {
    if (originRepo == null || resolvedSource == originRepo) return
    val filtered = filteredRepoLookup.lookupInRepo(packageName, originRepo) ?: return
    AppMessages.show(
        text = formatFilteredReasonMessage(context, filtered, fallbackName = displayName),
        duration = AppMessages.Duration.Long,
    )
}

private fun parseDeepLinkOrigin(raw: String?): AppSource? =
    when (raw) {
        AppSource.FDROID.name -> AppSource.FDROID
        AppSource.IZZY.name -> AppSource.IZZY
        else -> null
    }

private fun AppStoreViewModel.findKnownListing(packageName: String): UnifiedApp? =
    playUpdatesFlow.value.find { it.packageName == packageName }
        ?: searchResultsFlow.value.find { it.packageName == packageName }
        ?: playFullClustersFlow.value.values
            .asSequence()
            .flatten()
            .find { it.packageName == packageName }
