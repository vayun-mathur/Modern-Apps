package com.vayunmathur.office

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Top-level navigation routes for the Office app (shared nav framework). */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading screen shown until initial local state resolves. */
    @Serializable data object Loading : Route
    /** Offline home tab (sibling route, the start destination). */
    @Serializable data object OfflineHome : Route
    /** Online cloud-docs home tab (sibling route). */
    @Serializable data object OnlineHome : Route
    /** Editing a local/offline document (optionally identified by its source uri). */
    @Serializable data class OfflineEditor(val uri: String? = null) : Route
    /** Editing a cloud-synced document, identified by its document id. */
    @Serializable data class OnlineEditor(val docId: String) : Route

    /**
     * Delete/remove confirmation for one online document. The document it
     * acts on ([docId], its [title] and whether the user [owner]s it)
     * travels in the route, never as pending state in the online list.
     */
    @Serializable data class DeleteOnlineDocumentDialog(
        val docId: String,
        val title: String,
        val owner: Boolean,
    ) : Route

    /**
     * Go-to-slide picker for the presentation editor. [total] is the slide
     * count; the chosen index returns through the nav result registry.
     */
    @Serializable data class GoToSlideDialog(val total: Int) : Route

    /**
     * Full-screen slideshow for the presentation editor, starting at
     * [startIndex]; the final index returns through the nav result registry.
     */
    @Serializable data class SlideshowDialog(val startIndex: Int) : Route
}
