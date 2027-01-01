package com.vayunmathur.appstore.platform

import androidx.lifecycle.viewModelScope
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.InstalledInfo
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.platform.SourceFilter
import kotlinx.coroutines.launch

// ---- Library ----
// Moved from TvStoreViewModel.kt (FileLength split); behavior identical.

internal fun TvStoreViewModel.setLibraryFilter(filter: SourceFilter) {
    libraryFilterFlow.value = filter
}

/** Re-read the device's installed set, for the library screen appearing. */
internal fun TvStoreViewModel.refreshInstalled() {
    viewModelScope.launch {
        installedRepo.refresh()
        hasLoadedLibraryFlow.value = true
        refreshPlayInstalledPackages()
    }
}

/**
 * Ask Play which installed packages it actually hosts, for library attribution.
 *
 * Mirrors the phone's `refreshPlayInstalledPackages`: only packages no offline
 * source lists are worth asking about, and a failed lookup keeps the previous
 * answer rather than emptying the library.
 */
internal suspend fun TvStoreViewModel.refreshPlayInstalledPackages(
    enabled: Set<AppSource> = enabledSourcesFlow.value,
) {
    if (AppSource.PROPRIETARY !in enabled) {
        playInstalledPackagesFlow.value = emptySet()
        return
    }
    val index = catalog.indexSnapshot()
    val candidates =
        installedRepo.apps.value
            .map { it.packageName }
            .filter { it !in index }
    if (candidates.isEmpty()) {
        playInstalledPackagesFlow.value = emptySet()
        return
    }
    play.checkUpdates(candidates)?.map { it.packageName }?.toSet()?.let {
        playInstalledPackagesFlow.value = it
    }
}

/** An installed package as a listing, for the library screen. */
internal fun InstalledInfo.toTvListing(
    source: AppSource,
    expandedProprietary: Boolean = false,
) = UnifiedApp(
    packageName = packageName,
    source = source,
    name = name,
    versionName = versionName,
    versionCode = versionCode,
    lastUpdated = lastUpdateTime,
    isExpandedProprietary = expandedProprietary,
)
