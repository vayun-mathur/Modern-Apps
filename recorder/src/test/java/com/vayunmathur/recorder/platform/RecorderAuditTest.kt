package com.vayunmathur.recorder.platform

import android.app.Application
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.recorder.data.RecorderRepository
import com.vayunmathur.recorder.data.Recording
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Security, FileProvider, path-safety, and lifecycle hygiene regression tests for :recorder. */
@RunWith(RobolectricTestRunner::class)
class RecorderAuditTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun sampleRecording(
        fileName: String = "recording-1792782600000.m4a",
        transcript: String = "Private transcript text that must never be shared",
    ) = Recording(
        id = 7L,
        title = "Team memo",
        createdAt = 1_792_782_600_000L,
        durationMs = 15_000L,
        fileName = fileName,
        sizeBytes = 1_024L,
        transcript = transcript,
    )

    @Test
    fun repositoryRejectsPathTraversalAndResolvesSafeFiles() {
        val repo = RecorderRepository.get(app)
        val valid = assertNotNull(repo.fileFor(sampleRecording("recording-1792782600000.m4a")))
        assertEquals(repo.recordingsDir().canonicalFile, valid.parentFile)

        assertNull(repo.fileFor(sampleRecording("../secure_prefs.xml")))
        assertNull(repo.fileFor(sampleRecording("nested/file.m4a")))
        assertNull(repo.fileFor(sampleRecording("..")))
        assertNull(repo.fileFor(sampleRecording("")))
        assertNull(repo.newRecordingFile("../escape.m4a"))
    }

    @Test
    fun shareRecordingIntentRequiresRegularFileInsideRecordingsAndNeverIncludesTranscript() {
        val repo = RecorderRepository.get(app)
        val recording = sampleRecording()

        // Missing file is rejected cleanly instead of throwing.
        val missingFile = assertNotNull(repo.fileFor(recording))
        missingFile.delete()
        assertNull(shareRecordingIntent(app, recording, missingFile))

        // File outside configured recordings/ path is rejected cleanly instead of throwing.
        val outsideFile = File(app.filesDir, "outside-1792782600000.m4a").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        try {
            assertNull(shareRecordingIntent(app, recording, outsideFile))
        } finally {
            outsideFile.delete()
        }

        // Valid recording file in this test's app filesDir/recordings/ produces an audio-only FileProvider intent.
        val recordingsDir = File(app.filesDir, RecorderRepository.RECORDINGS_DIR).apply { mkdirs() }
        val audioFile = File(recordingsDir, recording.fileName).apply { writeBytes(byteArrayOf(4, 5)) }
        try {
            val intent = assertNotNull(shareRecordingIntent(app, recording, audioFile))
            assertEquals(Intent.ACTION_SEND, intent.action)
            assertEquals("audio/mp4", intent.type)
            assertEquals(recording.title, intent.getStringExtra(Intent.EXTRA_SUBJECT))
            assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            assertNotNull(intent.clipData)
            assertNull(intent.getStringExtra(Intent.EXTRA_TEXT))
            // Transcript must never leave the app in any string extra or clip label.
            val extras = intent.extras
            if (extras != null) {
                for (key in extras.keySet()) {
                    val value = extras.getString(key).orEmpty()
                    assertFalse(value.contains(recording.transcript))
                }
            }
            val clipLabel =
                intent.clipData
                    ?.description
                    ?.label
                    ?.toString()
                    .orEmpty()
            assertFalse(clipLabel.contains(recording.transcript))
        } finally {
            audioFile.delete()
        }
    }

    @Test
    fun audioPlayerHandlesMissingFileAndUnpreparedCallsSafely() {
        val player = AudioPlayer(onCompletion = {}, onError = {})
        val missing = File(app.filesDir, "does-not-exist-1792782600000.m4a")
        assertFalse(player.prepare(missing))
        assertFalse(player.isPlaying)
        assertEquals(0, player.positionMs)
        assertEquals(0, player.durationMs)
        assertFalse(player.play())
        player.pause()
        player.seekTo(500)
        player.release()
    }

    @Test
    fun audioRecorderReadAmplitudeReturnsZeroWhenIdle() {
        val recorder = AudioRecorder(app)
        assertFalse(recorder.isRecording)
        assertEquals(0, recorder.readAmplitude())
    }

    @Test
    fun viewModelFactoryRejectsUnknownViewModelClass() {
        class OtherViewModel : ViewModel()
        val factory = RecorderViewModelFactory(app, RecorderRepository.get(app))
        assertFailsWith<IllegalArgumentException> {
            factory.create(OtherViewModel::class.java)
        }
    }
}
