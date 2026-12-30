package com.vayunmathur.recorder.ui

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.recorder.Navigation
import com.vayunmathur.recorder.data.Recording
import com.vayunmathur.recorder.data.RecordingStore
import com.vayunmathur.recorder.platform.ActiveRecordingActions
import com.vayunmathur.recorder.platform.ActiveRecordingUiState
import com.vayunmathur.recorder.platform.RecordedTake
import com.vayunmathur.recorder.platform.RecorderViewModel
import com.vayunmathur.recorder.platform.RecordingCapture
import com.vayunmathur.recorder.ui.components.RECORDING_WAVEFORM_TAG
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Compose UI tests for the dedicated active recording page (`Route.Recording`) and navigation flow. */
@RunWith(RobolectricTestRunner::class)
class ActiveRecordingNavigationTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var testDir: File

    @Before
    fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        testDir =
            File(app.cacheDir, "active-recording-ui-test").apply {
                deleteRecursively()
                mkdirs()
            }
    }

    @After
    fun tearDown() {
        testDir.deleteRecursively()
    }

    @Test
    fun activeRecordingScreenRendersWaveformTimerStatusAndStopButton() {
        var stopClicks = 0
        var backClicks = 0
        composeRule.setContent {
            DynamicTheme(darkTheme = true) {
                ActiveRecordingScreen(
                    state =
                        ActiveRecordingUiState(
                            elapsedMs = 14_000L,
                            waveformLevels = SAMPLE_LEVELS,
                            isRecording = true,
                        ),
                    actions =
                        object : ActiveRecordingActions {
                            override fun stop() {
                                stopClicks += 1
                            }

                            override fun back() {
                                backClicks += 1
                            }
                        },
                )
            }
        }

        composeRule.onNodeWithText("Recording\u2026").assertIsDisplayed()
        composeRule.onNodeWithText("00:14").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Elapsed 00:14").assertIsDisplayed()
        composeRule.onNodeWithTag(RECORDING_WAVEFORM_TAG).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Stop recording").assertIsDisplayed().performClick()
        composeRule.onNodeWithContentDescription("Back").assertIsDisplayed().performClick()

        assertEquals(1, stopClicks)
        assertEquals(1, backClicks)
    }

    @Test
    fun startingRecordingTransitionsToDedicatedPageAndStoppingSavesAndReturns() {
        val store = FakeRecordingStore(testDir)
        val fakeCapture = FakeRecordingCapture()
        val viewModel = RecorderViewModel(app, store, SavedStateHandle(), fakeCapture)

        composeRule.setContent {
            DynamicTheme(darkTheme = true) {
                Navigation(viewModel)
            }
        }

        // Wait for Route.Loading to resolve onto Route.RecordingsList.
        composeRule.waitUntil(WAIT_TIMEOUT_MS) {
            composeRule.onAllNodesWithText("No recordings yet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Search").assertIsDisplayed()

        // Tap Start recording -> leaves home list onto dedicated Route.Recording page.
        composeRule.onNodeWithContentDescription("Start recording").performClick()
        composeRule.waitUntil(WAIT_TIMEOUT_MS) {
            composeRule.onAllNodesWithContentDescription("Stop recording").fetchSemanticsNodes().isNotEmpty() &&
                viewModel.waveformLevels.value.isNotEmpty()
        }
        composeRule.onNodeWithText("Recording\u2026").assertIsDisplayed()
        composeRule.onNodeWithTag(RECORDING_WAVEFORM_TAG).assertIsDisplayed()
        composeRule.onNodeWithText("No recordings yet").assertDoesNotExist()
        composeRule.onNodeWithText("Search").assertDoesNotExist()
        assertTrue(viewModel.isRecording.value)
        assertTrue(viewModel.waveformLevels.value.isNotEmpty())

        // Tap Stop recording -> saves to store and pops cleanly back to Route.RecordingsList.
        composeRule.onNodeWithContentDescription("Stop recording").performClick()
        composeRule.waitUntil(WAIT_TIMEOUT_MS) {
            composeRule.onAllNodesWithContentDescription("Start recording").fetchSemanticsNodes().isNotEmpty() &&
                store.snapshot().size == 1
        }
        composeRule.onNodeWithText("Recording\u2026").assertDoesNotExist()
        assertFalse(viewModel.isRecording.value)
        assertTrue(viewModel.waveformLevels.value.isEmpty())
        assertEquals(1, store.snapshot().size)
    }

    @Test
    fun backNavigationOnRecordingPageStopsAndSavesWithoutOrphanedRecording() {
        val store = FakeRecordingStore(testDir)
        val fakeCapture = FakeRecordingCapture()
        val viewModel = RecorderViewModel(app, store, SavedStateHandle(), fakeCapture)

        composeRule.setContent {
            DynamicTheme(darkTheme = true) {
                Navigation(viewModel)
            }
        }

        composeRule.waitUntil(WAIT_TIMEOUT_MS) {
            composeRule.onAllNodesWithText("No recordings yet").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithContentDescription("Start recording").performClick()
        composeRule.waitUntil(WAIT_TIMEOUT_MS) {
            composeRule.onAllNodesWithContentDescription("Stop recording").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitUntil(WAIT_TIMEOUT_MS) {
            composeRule.onAllNodesWithContentDescription("Start recording").fetchSemanticsNodes().isNotEmpty() &&
                store.snapshot().size == 1
        }
        assertFalse(viewModel.isRecording.value)
        assertFalse(fakeCapture.isRecording)
    }

    private class FakeRecordingStore(
        private val dir: File,
    ) : RecordingStore {
        private var nextId = 1L
        private val rows = MutableStateFlow<List<Recording>>(emptyList())

        override val recordings: Flow<List<Recording>> = rows

        fun snapshot(): List<Recording> = rows.value

        override fun recordingFlow(id: Long): Flow<Recording?> = rows.map { list -> list.firstOrNull { it.id == id } }

        override suspend fun getById(id: Long): Recording? = rows.value.firstOrNull { it.id == id }

        override suspend fun upsert(value: Recording): Long {
            val id = if (value.id == 0L) nextId++ else value.id
            val updated = value.copy(id = id)
            rows.value = (listOf(updated) + rows.value.filterNot { it.id == id }).sortedByDescending { it.createdAt }
            return id
        }

        override suspend fun updateTranscript(
            id: Long,
            transcript: String,
        ): Boolean {
            val existing = getById(id) ?: return false
            upsert(existing.copy(transcript = transcript))
            return true
        }

        override suspend fun rename(
            id: Long,
            title: String,
        ): Boolean {
            val existing = getById(id) ?: return false
            if (title.isBlank()) return false
            upsert(existing.copy(title = title))
            return true
        }

        override suspend fun delete(id: Long): Boolean {
            val existing = getById(id) ?: return false
            fileFor(existing).delete()
            rows.value = rows.value.filterNot { it.id == id }
            return true
        }

        override suspend fun deleteOrphanFile(fileName: String): Boolean = File(dir, fileName).delete()

        override fun fileFor(recording: Recording): File = File(dir, recording.fileName)

        override fun newRecordingFile(fileName: String): File {
            dir.mkdirs()
            return File(dir, fileName)
        }
    }

    private class FakeRecordingCapture : RecordingCapture {
        private val amplitudes = listOf(1_024, 6_400, 16_384, 28_000)
        private var sampleIndex = 0
        private var currentFile: File? = null

        override var isRecording: Boolean = false
            private set

        override fun start(file: File): Boolean {
            file.parentFile?.mkdirs()
            file.writeBytes(ByteArray(16) { 0x2A })
            currentFile = file
            isRecording = true
            return true
        }

        override fun readAmplitude(): Int {
            if (!isRecording) return 0
            val next = amplitudes[sampleIndex % amplitudes.size]
            sampleIndex += 1
            return next
        }

        override fun stop(): RecordedTake? {
            val file = currentFile ?: return null
            isRecording = false
            currentFile = null
            return RecordedTake(file = file, durationMs = 2_400L)
        }

        override fun discard() {
            isRecording = false
            currentFile?.delete()
            currentFile = null
        }
    }

    private companion object {
        private const val WAIT_TIMEOUT_MS = 5_000L
        private val SAMPLE_LEVELS = listOf(0.12f, 0.28f, 0.56f, 0.84f, 0.42f, 0.18f)
    }
}
