package com.vayunmathur.recorder.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.recorder.data.Recording
import com.vayunmathur.recorder.platform.RecordingDetailActions
import com.vayunmathur.recorder.platform.RecordingDetailUiState
import com.vayunmathur.recorder.platform.RecordingsListActions
import com.vayunmathur.recorder.platform.RecordingsListUiState
import com.vayunmathur.recorder.ui.dialogs.DeleteRecordingDialog
import com.vayunmathur.recorder.ui.dialogs.RenameRecordingDialog

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Store-listing images for `:recorder`, rendered from Compose previews.
 * Every route leaf has one capture here (see RouteScreenshotCoverage).
 * All fixtures are fixed constants so renders are reproducible.
 */
class MetadataPreviews {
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
    private val second =
        Recording(
            id = 2L,
            title = "Recording 2026-11-17 18:05",
            createdAt = 1_792_727_100_000L,
            durationMs = 12_000L,
            fileName = "recording-1792727100000.m4a",
            sizeBytes = 96_000L,
        )

    @PreviewTest
    @Preview(name = "1-recordings-list", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1RecordingsList() {
        DynamicTheme(darkTheme = true) {
            RecordingsListScreen(
                state =
                    RecordingsListUiState(
                        recordings = listOf(sample, second),
                        hasLoaded = true,
                    ),
                actions =
                    object : RecordingsListActions {
                        override fun openRecording(id: Long) = Unit

                        override fun toggleRecording() = Unit
                    },
                search = ScaffoldSearch(query = "", onQueryChange = {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-recording-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2RecordingDetail() {
        DynamicTheme(darkTheme = true) {
            RecordingDetailScreen(
                state =
                    RecordingDetailUiState(
                        recording = sample,
                        hasLoaded = true,
                        isPlaying = false,
                        positionMs = 30_000L,
                        durationMs = 65_000L,
                    ),
                actions =
                    object : RecordingDetailActions {
                        override fun back() = Unit

                        override fun togglePlayback() = Unit

                        override fun seekTo(targetMs: Long) = Unit

                        override fun rename() = Unit

                        override fun delete() = Unit

                        override fun share() = Unit

                        override fun transcribe() = Unit

                        override fun saveTranscript(text: String) = Unit
                    },
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-rename-recording-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3RenameRecordingDialog() {
        DynamicTheme(darkTheme = true) {
            RenameRecordingDialog(
                currentTitle = "Recording 2026-11-18 09:30",
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-delete-recording-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4DeleteRecordingDialog() {
        DynamicTheme(darkTheme = true) {
            DeleteRecordingDialog(
                title = "Recording 2026-11-18 09:30",
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "5-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5Loading() {
        DynamicTheme(darkTheme = true) {
            RecorderLoadingScreen(onToggleRecording = {})
        }
    }
}
