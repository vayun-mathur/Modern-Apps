package com.vayunmathur.logviewer

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Navigation destinations for the log viewer. */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading hold while the initial logcat buffer or error report loads. */
    @Serializable
    data object Loading : Route

    /** The log or report viewer — the one screen both entry points show. */
    @Serializable
    data object Viewer : Route

    /** Filter editor dialog destination; [initialFilter] is the regex it opens with. */
    @Serializable
    data class SetFilterDialog(
        val initialFilter: String,
    ) : Route
}
