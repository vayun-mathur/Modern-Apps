package com.vayunmathur.news

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

@Serializable
/** Navigation destinations for the news app. */
sealed interface Route : NavKey {
    @Serializable
    /** Startup loading destination shown until the initial Room cache emission lands. */
    data object Loading : Route

    @Serializable
    /** Merged story feed across all sources, ordered by source count. */
    data object Feed : Route

    @Serializable
    /** Story page for the story with [storyId] (see domain Story.id). */
    data class Story(
        val storyId: String,
    ) : Route

    @Serializable
    /** Clean reader (or original web view) for the article at [url]. */
    data class Reader(
        val url: String,
    ) : Route

    @Serializable
    /** Bookmarked articles, readable offline. */
    data object Saved : Route

    @Serializable
    /** Picker for the manually chosen Local news location preference. */
    data object LocalLocation : Route

    @Serializable
    /** Dialog for creating or editing a saved boolean curated feed (null [feedId] creates new). */
    data class CuratedFeedEditorDialog(
        val feedId: String? = null,
    ) : Route

    @Serializable
    /** Confirmation dialog before deleting a saved curated feed. */
    data class DeleteCuratedFeedDialog(
        val feedId: String,
        val feedName: String,
    ) : Route
}
