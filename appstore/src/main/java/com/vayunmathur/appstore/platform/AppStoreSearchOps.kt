package com.vayunmathur.appstore.platform

import androidx.lifecycle.viewModelScope
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.deduplicateCatalogAndRemote
import com.vayunmathur.appstore.data.searchCandidate
import com.vayunmathur.appstore.domain.SearchRanking
import com.vayunmathur.library.ui.friendlyErrorMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---- Search ----
// Moved from AppStoreViewModel.kt (FileLength split); behavior identical.

internal fun AppStoreViewModel.setSearchImpl(query: String) {
    queryFlow.value = query
    savedStateHandle[AppStoreViewModel.KEY_SEARCH_QUERY] = query
    searchJob?.cancel()
    if (query.isBlank()) {
        searchResultsFlow.value = emptyList()
        hasSearchedFlow.value = false
        isSearchingFlow.value = false
        return
    }
    searchJob =
        viewModelScope.launch {
            delay(AppStoreViewModel.SEARCH_DEBOUNCE_MS)
            isSearchingFlow.value = true
            searchPlayErrorFlow.value = ""
            val trimmed = query.trim()
            // The persisted choice, not the flow's optimistic default: a search fired on a
            // cold start must not query a source the user switched off (#845).
            val enabled = settings.readEnabledSources()

            // Local first and published immediately: offline catalogues are on disk, so
            // there is no reason to make the user wait on api.maproj.org before seeing anything.
            // Face rows join the local half only while a watch is connected;
            // the search state additionally drops them live on disconnect.
            val local =
                catalog
                    .searchLocal(trimmed)
                    .filter { it.source in enabled }
                    .filter {
                        it.source != AppSource.WATCH_FACES || wearSync.watchConnected.value
                    }
            searchResultsFlow.value = rank(local, trimmed)

            // When Proprietary is enabled, query api.maproj.org/api/play/search for apps not
            // yet cached in proprietary/repo and deduplicate cleanly by packageName.
            val remote = if (AppSource.PROPRIETARY in enabled) play.search(trimmed) else emptyList()
            val playError =
                if (AppSource.PROPRIETARY in enabled) {
                    play.lastError.value
                        ?.takeIf { it.isNotBlank() }
                        ?.let { context.getString(R.string.play_unavailable, context.friendlyErrorMessage(it)) }
                        .orEmpty()
                } else {
                    ""
                }
            searchPlayErrorFlow.value = playError
            searchResultsFlow.value = rank(merge(local, remote), trimmed)
            isSearchingFlow.value = false
            hasSearchedFlow.value = true
        }
}

/**
 * Combine catalogue and proxy hits, one row per package.
 *
 * Across different sources, [AppSource.PRIORITY] decides which row survives.
 * When both a signed `proprietary/repo` row and an on-demand proxy row exist for
 * the same package, [deduplicateCatalogAndRemote] keeps one unified entry.
 */
internal fun AppStoreViewModel.merge(vararg lists: List<UnifiedApp>): List<UnifiedApp> {
    val all = lists.asSequence().flatten().toList()
    return deduplicateCatalogAndRemote(
        local = all.filter { it.apkUrl != null },
        remote = all.filter { it.apkUrl == null },
    )
}

/** See [SearchRanking]: exact and prefix hits first, and nothing that answers no word. */
internal fun AppStoreViewModel.rank(
    apps: List<UnifiedApp>,
    query: String,
): List<UnifiedApp> = SearchRanking.rank(apps, query) { it.searchCandidate() }
