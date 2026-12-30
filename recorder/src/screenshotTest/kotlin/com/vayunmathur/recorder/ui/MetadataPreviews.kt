package com.vayunmathur.recorder.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.recorder.data.Recording
import com.vayunmathur.recorder.platform.ActiveRecordingActions
import com.vayunmathur.recorder.platform.ActiveRecordingUiState
import com.vayunmathur.recorder.platform.RecordingDetailActions
import com.vayunmathur.recorder.platform.RecordingDetailUiState
import com.vayunmathur.recorder.platform.RecordingsListActions
import com.vayunmathur.recorder.platform.RecordingsListUiState
import com.vayunmathur.recorder.ui.dialogs.DeleteRecordingDialog
import com.vayunmathur.recorder.ui.dialogs.RenameRecordingDialog
import kotlin.math.sin

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Deterministic sample waveform levels representing natural speech cadence. */
private val SAMPLE_WAVEFORM_LEVELS: List<Float> =
    List(48) { index ->
        val envelope = sin(index * 0.42) * 0.34 + sin(index * 1.13) * 0.24 + 0.44
        envelope.toFloat().coerceIn(0.08f, 0.96f)
    }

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

                        override fun startRecording() = Unit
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
            RecorderLoadingScreen(onStartRecording = {})
        }
    }

    @PreviewTest
    @Preview(name = "6-recording", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6Recording() {
        DynamicTheme(darkTheme = true) {
            ActiveRecordingScreen(
                state =
                    ActiveRecordingUiState(
                        elapsedMs = 14_000L,
                        waveformLevels = SAMPLE_WAVEFORM_LEVELS,
                        isRecording = true,
                    ),
                actions =
                    object : ActiveRecordingActions {
                        override fun stop() = Unit

                        override fun back() = Unit
                    },
            )
        }
    }
}
