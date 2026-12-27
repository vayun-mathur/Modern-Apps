package com.vayunmathur.photos.ui

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Contract for video edit route. */
@Serializable
sealed interface VideoEditRoute : NavKey {
    /** Immutable value describing simple edit video; carries id, uri. */
    @Serializable
    data class SimpleEditVideo(val id: Long, val uri: String? = null) : VideoEditRoute

    /** Immutable value describing advanced edit video; carries id, uri. */
    @Serializable
    data class EditVideo(val id: Long, val uri: String? = null) : VideoEditRoute

    /** Save dialog destination for the video being edited. */
    @Serializable
    data object SaveDialog : VideoEditRoute
}
