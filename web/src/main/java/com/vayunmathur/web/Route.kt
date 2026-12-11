package com.vayunmathur.web

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

// SCREENSHOT COVERAGE EXCEPTION: SearchImages: image results own a live paginated network fetch; no stateless slice for Layoutlib
/** Contract for route. */
@Serializable
sealed interface Route : NavKey {
    /** Startup placeholder shown while persisted tabs, preferences, and Room tables load. */
    @Serializable data object Loading : Route
    /** Singleton holding shields state and operations. */
    @Serializable data object Browser : Route
    /** Browsing history route. */
    @Serializable data object History : Route
    /** Bookmarks route. */
    @Serializable data object Bookmarks : Route
    /** Browser settings route. */
    @Serializable data object Settings : Route
    /** Downloads route. */
    @Serializable data object Downloads : Route
    /** Per-site data management route. */
    @Serializable data object SiteData : Route
    /** Installed sites (PWAs) route. */
    @Serializable data object InstalledSites : Route
    /**
     * MA Search sibling routes for one [query]: Text, Images and News are
     * peers under the Browser tab (see `SearchResultsPage`'s nested nav
     * host). Swipe/tab switches replace the sibling on its stack, so each
     * kind keeps its own fetch state and Back returns to browsing.
     */
    @Serializable data class SearchText(val query: String) : Route
    /** Images sibling of [SearchText]; carries the same query. */
    @Serializable data class SearchImages(val query: String) : Route
    /** News sibling of [SearchText]; carries the same query. */
    @Serializable data class SearchNews(val query: String) : Route
    /** Shields settings route. */
    @Serializable data object Shields : Route
    /** New bookmark folder dialog. */
    @Serializable data object NewFolderDialog : Route
    /** Delete one bookmark dialog; identity and label travel in the route. */
    @Serializable data class DeleteBookmarkDialog(val bookmarkId: Long, val title: String, val url: String) : Route
    /** Delete one bookmark folder dialog; identity and name travel in the route. */
    @Serializable data class DeleteFolderDialog(val folderId: Long, val folderName: String) : Route
    /** Clear all browsing history dialog. */
    @Serializable data object ClearHistoryDialog : Route
    /** Cache mode picker dialog. */
    @Serializable data object CacheModeDialog : Route
    /** Search engine picker dialog. */
    @Serializable data object SearchEngineDialog : Route
    /** Clear browsing data dialog. */
    @Serializable data object ClearBrowsingDataDialog : Route
}
