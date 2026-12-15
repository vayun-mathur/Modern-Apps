package com.vayunmathur.recorder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.DetailSection
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.data.Recording
import com.vayunmathur.recorder.platform.RecordingDetailActions
import com.vayunmathur.recorder.platform.RecordingDetailUiState
import com.vayunmathur.recorder.platform.RecordingsListActions
import com.vayunmathur.recorder.platform.RecordingsListUiState

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Non-store translation previews (`group = "translate"`) covering empty states,
 * active recording, detail placeholder, transcription states, and messenger snackbars
 * so every UI string has a red-box capture in `metadata_data/photos/recorder/strings.json`.
 */
class TranslatePreviews {
    private val sample =
        Recording(
            id = 1L,
            title = "Recording 2026-11-18 09:30",
            createdAt = 1_792_782_600_000L,
            durationMs = 65_000L,
            fileName = "recording-1792782600000.m4a",
            sizeBytes = 512_000L,
            transcript = "Quick note about the project timeline.",
        )

    private val withoutTranscript =
        Recording(
            id = 2L,
            title = "Recording 2026-11-17 18:05",
            createdAt = 1_792_727_100_000L,
            durationMs = 45_000L,
            fileName = "recording-1792727100000.m4a",
            sizeBytes = 320_000L,
            transcript = "",
        )

    private val noOpListActions =
        object : RecordingsListActions {
            override fun openRecording(id: Long) = Unit

            override fun toggleRecording() = Unit
        }

    private val noOpDetailActions =
        object : RecordingDetailActions {
            override fun back() = Unit

            override fun togglePlayback() = Unit

            override fun seekTo(targetMs: Long) = Unit

            override fun rename() = Unit

            override fun delete() = Unit

            override fun share() = Unit

            override fun transcribe() = Unit

            override fun saveTranscript(text: String) = Unit
        }

    @PreviewTest
    @Preview(name = "90-empty-list", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90EmptyList() {
        DynamicTheme(darkTheme = true) {
            RecordingsListScreen(
                state = RecordingsListUiState(recordings = emptyList(), hasLoaded = true),
                actions = noOpListActions,
                search =
                    ScaffoldSearch(
                        query = "",
                        onQueryChange = {},
                        placeholder = stringResource(R.string.search),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-empty-search", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91EmptySearch() {
        DynamicTheme(darkTheme = true) {
            RecordingsListScreen(
                state = RecordingsListUiState(recordings = emptyList(), hasLoaded = true),
                actions = noOpListActions,
                search =
                    ScaffoldSearch(
                        query = "standup",
                        onQueryChange = {},
                        placeholder = stringResource(R.string.search),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-active-recording", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92ActiveRecording() {
        DynamicTheme(darkTheme = true) {
            RecordingsListScreen(
                state =
                    RecordingsListUiState(
                        recordings = listOf(sample),
                        hasLoaded = true,
                        isRecording = true,
                        elapsedMs = 42_000L,
                    ),
                actions = noOpListActions,
                search =
                    ScaffoldSearch(
                        query = "",
                        onQueryChange = {},
                        placeholder = stringResource(R.string.search),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-detail-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93DetailPlaceholder() {
        DynamicTheme(darkTheme = true) {
            Surface(modifier = Modifier.fillMaxSize()) {
                RecordingDetailPlaceholder(
                    isRecording = false,
                    elapsedMs = 0L,
                    onToggleRecording = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-detail-placeholder-recording", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94DetailPlaceholderRecording() {
        DynamicTheme(darkTheme = true) {
            Surface(modifier = Modifier.fillMaxSize()) {
                RecordingDetailPlaceholder(
                    isRecording = true,
                    elapsedMs = 42_000L,
                    onToggleRecording = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-detail-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95DetailNotFound() {
        DynamicTheme(darkTheme = true) {
            RecordingDetailScreen(
                state = RecordingDetailUiState(recording = null, hasLoaded = true),
                actions = noOpDetailActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-detail-playing-no-transcript", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96DetailPlayingNoTranscript() {
        DynamicTheme(darkTheme = true) {
            RecordingDetailScreen(
                state =
                    RecordingDetailUiState(
                        recording = withoutTranscript,
                        hasLoaded = true,
                        isPlaying = true,
                        positionMs = 15_000L,
                        durationMs = 45_000L,
                    ),
                actions = noOpDetailActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-detail-transcribing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97DetailTranscribing() {
        DynamicTheme(darkTheme = true) {
            RecordingDetailScreen(
                state =
                    RecordingDetailUiState(
                        recording = withoutTranscript,
                        hasLoaded = true,
                        isPlaying = false,
                        positionMs = 0L,
                        durationMs = 45_000L,
                        isTranscribing = true,
                        liveTranscript = "Reviewing the release checklist",
                    ),
                actions = noOpDetailActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-list-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98ListSnackbars() {
        DynamicTheme(darkTheme = true) {
            Box(modifier = Modifier.fillMaxSize()) {
                RecordingsListScreen(
                    state = RecordingsListUiState(recordings = listOf(sample), hasLoaded = true),
                    actions = noOpListActions,
                    search =
                        ScaffoldSearch(
                            query = "",
                            onQueryChange = {},
                            placeholder = stringResource(R.string.search),
                        ),
                )
                SnackbarOverlay(
                    messages =
                        listOf(
                            stringResource(R.string.recording_saved),
                            stringResource(R.string.recording_failed),
                            stringResource(R.string.recording_interrupted),
                            stringResource(R.string.microphone_permission_needed),
                            stringResource(R.string.storage_error),
                        ),
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99-detail-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99DetailSnackbars() {
        DynamicTheme(darkTheme = true) {
            Box(modifier = Modifier.fillMaxSize()) {
                RecordingDetailScreen(
                    state =
                        RecordingDetailUiState(
                            recording = sample,
                            hasLoaded = true,
                            isPlaying = false,
                            positionMs = 30_000L,
                            durationMs = 65_000L,
                        ),
                    actions = noOpDetailActions,
                )
                SnackbarOverlay(
                    messages =
                        listOf(
                            stringResource(R.string.share_failed),
                            stringResource(R.string.playback_failed),
                            stringResource(R.string.transcript_unavailable),
                            stringResource(R.string.transcript_saved),
                            stringResource(R.string.transcript_no_speech),
                            stringResource(R.string.speech_recognition_error),
                            stringResource(R.string.recognizer_busy),
                        ),
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99a-transcript-empty-hint", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aTranscriptEmptyHint() {
        DynamicTheme(darkTheme = true) {
            DetailScaffold(
                title = withoutTranscript.title,
                onNavigateBack = {},
            ) {
                DetailSection(stringResource(R.string.transcript)) {
                    OutlinedTextField(
                        value = "",
                        onValueChange = {},
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(stringResource(R.string.transcript_empty_hint)) },
                        minLines = 3,
                        maxLines = 8,
                    )
                }
            }
        }
    }

    @Composable
    private fun SnackbarOverlay(
        messages: List<String>,
        modifier: Modifier = Modifier,
    ) {
        Column(
            modifier = modifier.fillMaxWidth().padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            for (message in messages) {
                Snackbar {
                    Text(message)
                }
            }
        }
    }
}
