package com.vayunmathur.recorder.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap E2E for Recorder: in-app search over real recorded takes and the
 * detail playback/transcript outcome surface.
 *
 * Recording is driven via UI actions (`Start recording` / `Stop recording`),
 * playback is verified via `Play recording` -> `Pause playback` (or honest
 * `Playback failed`), and transcription is verified via its real outcome
 * surface (`Transcribing…`, `On-device speech recognition unavailable`,
 * `No speech recognized`, recognizer/playback error, or `Re-transcribe`).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Before
    fun setUp() {
        RecorderE2eHarness.clearRecordingsAndFiles()
    }

    @After
    fun tearDown() {
        RecorderE2eHarness.clearRecordingsAndFiles()
    }

    @Test
    fun search_recordTwoNamedTakes_searchOne_otherAbsent() {
        val device = RecorderE2eHarness.launchRecorder()
        recordAndRename(device, TITLE_ALPHA)
        recordAndRename(device, TITLE_BETA)

        RecorderE2eHarness.setSearchQuery(device, TITLE_ALPHA)
        assertTrue(
            "searched take never appeared in filtered list",
            RecorderE2eHarness.pollUntil { device.findObject(By.text(TITLE_ALPHA)) != null },
        )
        assertTrue(
            "non-matching take still listed under search",
            RecorderE2eHarness.pollUntil { device.findObject(By.text(TITLE_BETA)) == null },
        )

        RecorderE2eHarness.clearSearchViaBack(device)
        assertTrue(
            "other take did not return after clearing search",
            RecorderE2eHarness.pollUntil { device.findObject(By.text(TITLE_BETA)) != null },
        )

        deleteRecording(device, TITLE_ALPHA)
        deleteRecording(device, TITLE_BETA)
        assertEquals(RecorderE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun detail_playbackAndTranscriptScreen_honestOutcomes() {
        val device = RecorderE2eHarness.launchRecorder()
        recordAndRename(device, TITLE_DETAIL, durationMs = DETAIL_RECORD_MS)
        RecorderE2eHarness.openRecording(device, TITLE_DETAIL)

        // Wait for AudioPlayer.prepare() to enable Play or report Playback failed.
        val ready = RecorderE2eHarness.waitForPlayButtonReadyOrFailed(device)
        if (ready) {
            val play = RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.PLAY_RECORDING)
            play.click()
            val playback =
                RecorderE2eHarness.waitAnyDescOrText(
                    device,
                    RecorderE2eHarness.PAUSE_PLAYBACK,
                    RecorderE2eHarness.PLAYBACK_FAILED,
                )
            assertTrue(
                "playback produced neither Pause playback nor Playback failed: $playback",
                playback == RecorderE2eHarness.PAUSE_PLAYBACK || playback == RecorderE2eHarness.PLAYBACK_FAILED,
            )
            if (playback == RecorderE2eHarness.PAUSE_PLAYBACK) {
                device.findObject(By.desc(RecorderE2eHarness.PAUSE_PLAYBACK))?.click()
                RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.PLAY_RECORDING)
            }
        }

        // Transcript surface: section heading, empty field, Transcribe button, and honest outcome.
        RecorderE2eHarness.scrollToText(device, RecorderE2eHarness.TRANSCRIPT)
        assertNotNull(
            "transcript editor field never appeared",
            device.findObject(By.pkg(RecorderE2eHarness.packageName).clazz(RecorderE2eHarness.EDIT_TEXT_CLASS)),
        )
        RecorderE2eHarness.clickText(device, RecorderE2eHarness.TRANSCRIBE, settleMs = 0L)
        val outcome =
            RecorderE2eHarness.waitAnyText(
                device,
                RecorderE2eHarness.TRANSCRIBING,
                RecorderE2eHarness.TRANSCRIPT_PLAYBACK_HINT,
                RecorderE2eHarness.TRANSCRIPT_UNAVAILABLE,
                RecorderE2eHarness.NO_SPEECH,
                RecorderE2eHarness.SPEECH_RECOGNITION_ERROR,
                RecorderE2eHarness.RECOGNIZER_BUSY,
                RecorderE2eHarness.PLAYBACK_FAILED,
                RecorderE2eHarness.TRANSCRIPT_SAVED,
                RecorderE2eHarness.RETRANSCRIBE,
            )
        assertTrue(
            "transcribe produced an unexpected state: $outcome",
            outcome in HONEST_TRANSCRIBE_OUTCOMES,
        )
        if (outcome == RecorderE2eHarness.TRANSCRIBING || outcome == RecorderE2eHarness.TRANSCRIPT_PLAYBACK_HINT) {
            assertTrue(
                "transcription did not settle before deleting recording",
                RecorderE2eHarness.pollUntil(TRANSCRIBE_SETTLE_TIMEOUT_MS, RecorderE2eHarness.FAST_POLL_MS) {
                    device.findObject(
                        By.pkg(RecorderE2eHarness.packageName).text(RecorderE2eHarness.TRANSCRIBING),
                    ) == null
                },
            )
        }

        RecorderE2eHarness.deleteRecordingFromDetail(device)
        assertEquals(RecorderE2eHarness.packageName, device.currentPackageName)
    }

    private fun recordAndRename(
        device: androidx.test.uiautomator.UiDevice,
        title: String,
        durationMs: Long = RecorderE2eHarness.RECORD_MS,
    ) {
        val rowsBefore =
            device.findObjects(By.textContains(RecorderE2eHarness.RECORDING_PREFIX)).size +
                listOf(TITLE_ALPHA, TITLE_BETA, TITLE_DETAIL).count {
                    device.findObject(By.text(it)) != null
                }
        RecorderE2eHarness.recordTake(device, durationMs)
        assertTrue(
            "stopping saved no recording",
            RecorderE2eHarness.pollUntil {
                device.findObjects(By.textContains(RecorderE2eHarness.RECORDING_PREFIX)).size +
                    listOf(TITLE_ALPHA, TITLE_BETA, TITLE_DETAIL).count {
                        device.findObject(By.text(it)) != null
                    } > rowsBefore
            },
        )
        val rows = device.findObjects(By.textContains(RecorderE2eHarness.RECORDING_PREFIX))
        assertTrue("no unrenamed recording row to rename", rows.isNotEmpty())
        rows.first().click()
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.SHARE_RECORDING)
        RecorderE2eHarness.renameFromDetail(device, title)
        assertTrue(
            "renamed title never appeared",
            RecorderE2eHarness.pollUntil { device.findObject(By.text(title)) != null },
        )
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.BACK_DESC).click()
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.START_RECORDING)
    }

    private fun deleteRecording(
        device: androidx.test.uiautomator.UiDevice,
        title: String,
    ) {
        RecorderE2eHarness.openRecording(device, title)
        RecorderE2eHarness.deleteRecordingFromDetail(device)
        assertTrue(
            "deleted recording is still listed: $title",
            RecorderE2eHarness.pollUntil { device.findObject(By.text(title)) == null },
        )
    }

    private companion object {
        private const val DETAIL_RECORD_MS = 2_800L
        private const val TRANSCRIBE_SETTLE_TIMEOUT_MS = 30_000L
        private const val TITLE_ALPHA = "FeatureGap Alpha Take"
        private const val TITLE_BETA = "FeatureGap Beta Take"
        private const val TITLE_DETAIL = "FeatureGap Detail Take"
        private val HONEST_TRANSCRIBE_OUTCOMES =
            setOf(
                RecorderE2eHarness.TRANSCRIBING,
                RecorderE2eHarness.TRANSCRIPT_PLAYBACK_HINT,
                RecorderE2eHarness.TRANSCRIPT_UNAVAILABLE,
                RecorderE2eHarness.NO_SPEECH,
                RecorderE2eHarness.SPEECH_RECOGNITION_ERROR,
                RecorderE2eHarness.RECOGNIZER_BUSY,
                RecorderE2eHarness.PLAYBACK_FAILED,
                RecorderE2eHarness.TRANSCRIPT_SAVED,
                RecorderE2eHarness.RETRANSCRIBE,
            )
    }
}
