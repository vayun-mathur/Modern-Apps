package com.vayunmathur.musichoarder

import com.vayunmathur.library.util.NavKey
import com.vayunmathur.musichoarder.domain.CollectionKind
import kotlinx.serialization.Serializable

/** Navigation destinations for MA MusicHoarder. */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading destination held until initial Room emissions arrive. */
    @Serializable
    data object Loading : Route

    /** Search & bulk URL ingestion tab. */
    @Serializable
    data object Discover : Route

    /** Live concurrent download queue tab. */
    @Serializable
    data object Queue : Route

    /** Completed hoard history & inline tag editor tab. */
    @Serializable
    data object Library : Route

    /** Format, concurrency, folder layout, and tagging settings tab. */
    @Serializable
    data object Settings : Route

    /** Detail screen for a YouTube Music album, playlist, or artist discography. */
    @Serializable
    data class CollectionDetail(
        val browseId: String,
        val title: String,
        val kind: CollectionKind,
    ) : Route

    /** Dialog for pasting single or bulk YouTube / YouTube Music URLs. */
    @Serializable
    data object PasteUrlDialog : Route

    /** Dialog for editing audio metadata tags for [videoId] before or after saving. */
    @Serializable
    data class TagEditorDialog(
        val videoId: String,
    ) : Route

    /** Confirmation dialog for clearing completed entries from Library history. */
    @Serializable
    data object ClearCompletedDialog : Route
}
