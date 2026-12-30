package com.vayunmathur.recorder

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Navigation destinations for the recorder app. */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading route shown until the initial Room recordings emission arrives. */
    @Serializable
    data object Loading : Route

    /** The recordings list; hosts search and the start-recording button. */
    @Serializable
    data object RecordingsList : Route

    /** Dedicated full-screen active recording page with live waveform and stop control. */
    @Serializable
    data object Recording : Route

    /** Playback detail for the recording identified by [id]. */
    @Serializable
    data class RecordingDetail(
        val id: Long,
    ) : Route

    /** Rename dialog for recording [id], seeded with [currentTitle]. */
    @Serializable
    data class RenameRecordingDialog(
        val id: Long,
        val currentTitle: String,
    ) : Route

    /** Delete confirmation for recording [id] titled [title]. */
    @Serializable
    data class DeleteRecordingDialog(
        val id: Long,
        val title: String,
    ) : Route
}
