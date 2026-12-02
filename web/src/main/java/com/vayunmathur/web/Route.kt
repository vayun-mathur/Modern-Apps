package com.vayunmathur.web

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Contract for route. */
@Serializable
sealed interface Route : NavKey {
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
