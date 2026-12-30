package com.vayunmathur.recorder.platform

import com.vayunmathur.recorder.data.Recording

/** State the recordings list screen renders: rows plus two-pane selection state. */
data class RecordingsListUiState(
    val recordings: List<Recording> = emptyList(),
    val hasLoaded: Boolean = false,
    /** Currently open detail recording id in two-pane layouts, for active-row highlighting. */
    val activeRecordingId: Long? = null,
)

/** Callbacks the recordings list screen invokes; bound by its page. */
interface RecordingsListActions {
    fun openRecording(id: Long)

    fun startRecording()
}

/** State the dedicated active-recording screen renders: live timer and scrolling waveform. */
data class ActiveRecordingUiState(
    val elapsedMs: Long = 0L,
    val waveformLevels: List<Float> = emptyList(),
    val isRecording: Boolean = true,
)

/** Callbacks the dedicated active-recording screen invokes; bound by its page. */
interface ActiveRecordingActions {
    fun stop()

    fun back()
}

/** State the recording detail (player) screen renders. */
data class RecordingDetailUiState(
    val recording: Recording? = null,
    val hasLoaded: Boolean = false,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    /** True while the on-device transcriber is running. */
    val isTranscribing: Boolean = false,
    /** Live assembled text while transcribing (segments plus the current partial). */
    val liveTranscript: String = "",
    /** True while a new recording is in progress (possible alongside detail on two-pane layouts). */
    val isRecording: Boolean = false,
)

/** Callbacks the recording detail screen invokes; bound by its page. */
interface RecordingDetailActions {
    fun back()

    fun togglePlayback()

    fun seekTo(targetMs: Long)

    fun rename()

    fun delete()

    fun share()

    fun transcribe()

    fun saveTranscript(text: String)
}
