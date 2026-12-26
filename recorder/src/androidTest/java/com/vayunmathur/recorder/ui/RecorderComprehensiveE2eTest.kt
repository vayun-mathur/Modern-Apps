package com.vayunmathur.recorder.ui

import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.recorder.platform.shareRecordingIntent
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive offline E2E coverage across every `:recorder` user action and
 * app state using deterministic Room + WAV fixtures:
 * - Seeded list ordering (newest first) & formatted duration/size metadata
 * - Search by title, search by private transcript, no-matching empty state,
 *   clear via trailing Close button and via system Back
 * - Playback controls (Play -> Pause playback -> Play), Seek slider forward &
 *   back to start, ON_STOP background pause, and top-bar Back navigation
 * - Transcript empty state, manual edit + Save persistence + trim + button flip
 *   (`Transcribe` -> `Re-transcribe`) + list searchability + clearing back to empty
 * - Rename dialog: blank-title Save disabled, Cancel preserves, Confirm sanitizes
 * - Delete dialog: confirmation body, Cancel preserves, Confirm removes row/detail/file
 * - Missing audio file error state (disabled Play/Slider + Share failure)
 * - Share intent audio-only privacy guarantee + UI share tap recovery
 * - Recording-not-found detail state when row disappears while viewing detail
 * - Multiple live takes ordering & MPEG-4/AAC audio-track verification
 */
@RunWith(AndroidJUnit4::class)
class RecorderComprehensiveE2eTest {
    @Before
    fun setUp() {
        RecorderE2eHarness.clearRecordingsAndFiles()
    }

    @After
    fun tearDown() {
        RecorderE2eHarness.clearRecordingsAndFiles()
    }

    @Test
    fun seededList_newestFirstOrdering_displaysFormattedMetadata() {
        RecorderE2eHarness.seedRecording(
            title = "Older Take",
            createdAt = RecorderE2eHarness.FIXED_TIME_OLDER,
            durationMs = 5_000L,
            fileName = "seed-older.wav",
            writePlayableAudio = false,
            sizeBytes = 512L,
        )
        RecorderE2eHarness.seedRecording(
            title = "Middle Take",
            createdAt = RecorderE2eHarness.FIXED_TIME_MID,
            durationMs = 125_000L,
            fileName = "seed-middle.wav",
            writePlayableAudio = false,
            sizeBytes = 1_536L,
        )
        RecorderE2eHarness.seedRecording(
            title = "Newest Take",
            createdAt = RecorderE2eHarness.FIXED_TIME_NEWER,
            durationMs = 3_661_000L,
            fileName = "seed-newest.wav",
            writePlayableAudio = false,
            sizeBytes = 2_097_152L,
        )

        val device = RecorderE2eHarness.launchRecorder()
        val newest = RecorderE2eHarness.waitText(device, "Newest Take")
        val middle = RecorderE2eHarness.waitText(device, "Middle Take")
        val older = RecorderE2eHarness.waitText(device, "Older Take")

        assertNull(
            "empty state must not render when recordings exist",
            device.findObject(By.text(RecorderE2eHarness.NO_RECORDINGS)),
        )
        assertTrue(
            "newest recording should appear above middle recording",
            newest.visibleBounds.top < middle.visibleBounds.top,
        )
        assertTrue(
            "middle recording should appear above older recording",
            middle.visibleBounds.top < older.visibleBounds.top,
        )
        assertNotNull("expected 1:01:01 · 2.0 MB metadata", device.findObject(By.textContains("1:01:01")))
        assertNotNull("expected 2:05 · 1.5 KB metadata", device.findObject(By.textContains("2:05")))
        assertNotNull("expected 0:05 · 512 B metadata", device.findObject(By.textContains("0:05")))
    }

    @Test
    fun search_titleAndTranscript_noMatches_clearViaCloseAndBack() {
        RecorderE2eHarness.seedRecording(
            title = "Morning Standup",
            createdAt = RecorderE2eHarness.FIXED_TIME_NEWER,
            durationMs = 10_000L,
            fileName = "seed-standup.wav",
            transcript = "Discuss launch milestone and release checklist",
        )
        RecorderE2eHarness.seedRecording(
            title = "Grocery Reminder",
            createdAt = RecorderE2eHarness.FIXED_TIME_OLDER,
            durationMs = 8_000L,
            fileName = "seed-grocery.wav",
            transcript = "Pick up oat milk and espresso beans",
        )

        val device = RecorderE2eHarness.launchRecorder()
        RecorderE2eHarness.waitText(device, "Morning Standup")
        RecorderE2eHarness.waitText(device, "Grocery Reminder")

        // Search by title.
        RecorderE2eHarness.setSearchQuery(device, "standup")
        assertTrue(
            "title search did not keep matching recording",
            RecorderE2eHarness.pollUntil { device.findObject(By.text("Morning Standup")) != null },
        )
        assertTrue(
            "title search did not filter out non-matching recording",
            RecorderE2eHarness.pollUntil { device.findObject(By.text("Grocery Reminder")) == null },
        )

        // Clear via trailing Close button.
        RecorderE2eHarness.clearSearchViaCloseButton(device)
        assertTrue(
            "both recordings did not return after Close clear",
            RecorderE2eHarness.pollUntil {
                device.findObject(By.text("Morning Standup")) != null &&
                    device.findObject(By.text("Grocery Reminder")) != null
            },
        )

        // Search by Recorder-private transcript text (absent from title).
        RecorderE2eHarness.setSearchQuery(device, "espresso")
        assertTrue(
            "transcript search did not match Grocery Reminder",
            RecorderE2eHarness.pollUntil { device.findObject(By.text("Grocery Reminder")) != null },
        )
        assertTrue(
            "transcript search did not filter out Morning Standup",
            RecorderE2eHarness.pollUntil { device.findObject(By.text("Morning Standup")) == null },
        )

        // Search with no matching recordings.
        RecorderE2eHarness.setSearchQuery(device, "zzz-no-such-recording")
        RecorderE2eHarness.waitText(device, RecorderE2eHarness.NO_MATCHING_RECORDINGS)
        assertNull(
            "No recordings yet must not replace No matching recordings during search",
            device.findObject(By.text(RecorderE2eHarness.NO_RECORDINGS)),
        )

        // Clear via BackHandler.
        RecorderE2eHarness.clearSearchViaBack(device)
        assertTrue(
            "clearing search via Back did not restore full recordings list",
            RecorderE2eHarness.pollUntil {
                device.findObject(By.text("Morning Standup")) != null &&
                    device.findObject(By.text("Grocery Reminder")) != null &&
                    device.findObject(By.text(RecorderE2eHarness.NO_MATCHING_RECORDINGS)) == null
            },
        )
        assertEquals(RecorderE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun playback_playPause_seekSlider_backgroundPause_andBackNavigation() {
        RecorderE2eHarness.seedRecording(
            title = "Seekable Memo",
            createdAt = RecorderE2eHarness.FIXED_TIME_NEWER,
            durationMs = 6_000L,
            fileName = "seed-seekable.wav",
            writePlayableAudio = true,
        )

        val device = RecorderE2eHarness.launchRecorder()
        RecorderE2eHarness.openRecording(device, "Seekable Memo")
        assertTrue(
            "seeded WAV recording should prepare cleanly",
            RecorderE2eHarness.waitForPlayButtonReadyOrFailed(device),
        )

        val playButton = RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.PLAY_RECORDING)
        val slider = RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.PLAYBACK_POSITION)
        assertTrue("Play button should be enabled", RecorderE2eHarness.isNodeOrClickableAncestorEnabled(playButton))
        assertTrue("Seek slider should be enabled", RecorderE2eHarness.isNodeOrClickableAncestorEnabled(slider))
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.ELAPSED_ZERO)
        RecorderE2eHarness.waitDesc(device, "${RecorderE2eHarness.TOTAL_DURATION_PREFIX}0:06")

        // Play -> Pause playback -> Play recording.
        playButton.click()
        val pauseButton = RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.PAUSE_PLAYBACK)
        pauseButton.click()
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.PLAY_RECORDING)

        // Seek forward on the playback slider and confirm elapsed updates away from 0:00.
        val bounds = RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.PLAYBACK_POSITION).visibleBounds
        val forwardX = bounds.left + (bounds.width() * SEEK_FORWARD_FRACTION).toInt()
        device.click(forwardX, bounds.centerY())
        assertTrue(
            "seeking forward did not advance elapsed time from 0:00",
            RecorderE2eHarness.pollUntil(RecorderE2eHarness.SHORT_TIMEOUT_MS, RecorderE2eHarness.FAST_POLL_MS) {
                device.findObject(By.desc(RecorderE2eHarness.ELAPSED_ZERO)) == null &&
                    device.findObject(By.descContains(RecorderE2eHarness.ELAPSED_PREFIX)) != null
            },
        )

        // Seek back to start.
        val startX = bounds.left + (bounds.width() * SEEK_START_FRACTION).toInt()
        device.click(startX, bounds.centerY())
        assertTrue(
            "seeking to start did not reset elapsed time to 0:00",
            RecorderE2eHarness.pollUntil(RecorderE2eHarness.SHORT_TIMEOUT_MS, RecorderE2eHarness.FAST_POLL_MS) {
                device.findObject(By.desc(RecorderE2eHarness.ELAPSED_ZERO)) != null
            },
        )

        // Backgrounding (ON_STOP) must pause active playback.
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.PLAY_RECORDING).click()
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.PAUSE_PLAYBACK)
        RecorderE2eHarness.backgroundRecorder(device)
        RecorderE2eHarness.bringRecorderToFront(device)
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.PLAY_RECORDING)
        assertNull(
            "playback should pause on ON_STOP instead of remaining playing",
            device.findObject(By.desc(RecorderE2eHarness.PAUSE_PLAYBACK)),
        )

        // Back button returns to list cleanly.
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.BACK_DESC).click()
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.START_RECORDING)
        assertEquals(RecorderE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun transcript_editSave_persistsAndFlipsToRetranscribe_thenClearRestoresEmpty() {
        val seeded =
            RecorderE2eHarness.seedRecording(
                title = "Transcript Memo",
                createdAt = RecorderE2eHarness.FIXED_TIME_NEWER,
                durationMs = 4_000L,
                fileName = "seed-transcript.wav",
                transcript = "",
                writePlayableAudio = true,
            )

        val device = RecorderE2eHarness.launchRecorder()
        RecorderE2eHarness.openRecording(device, seeded.title)

        // Empty transcript state: Transcribe shown, Re-transcribe & Save absent.
        RecorderE2eHarness.scrollToText(device, RecorderE2eHarness.TRANSCRIPT)
        RecorderE2eHarness.scrollToText(device, RecorderE2eHarness.TRANSCRIBE)
        assertNull(
            "Re-transcribe should not appear for an empty transcript",
            device.findObject(By.text(RecorderE2eHarness.RETRANSCRIBE)),
        )
        assertNull(
            "Save button must stay hidden when there are no transcript edits",
            device.findObject(By.text(RecorderE2eHarness.SAVE)),
        )

        // Type transcript with surrounding whitespace -> Save appears -> Save trims & persists.
        val field =
            device.findObject(
                By.pkg(RecorderE2eHarness.packageName).clazz(RecorderE2eHarness.EDIT_TEXT_CLASS),
            )
        assertNotNull("transcript editor field not found", field)
        requireNotNull(field).click()
        field.setText("  Budget review notes  ")
        RecorderE2eHarness.clickText(device, RecorderE2eHarness.SAVE)

        assertTrue(
            "Save button did not disappear and flip Transcribe to Re-transcribe",
            RecorderE2eHarness.pollUntil {
                device.findObject(By.text(RecorderE2eHarness.SAVE)) == null &&
                    device.findObject(By.text(RecorderE2eHarness.RETRANSCRIBE)) != null
            },
        )
        assertEquals(
            "saved transcript should be trimmed in Room",
            "Budget review notes",
            runBlocking { RecorderE2eHarness.repository().getById(seeded.id)?.transcript },
        )

        // Navigate back to list and confirm saved transcript is immediately searchable.
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.BACK_DESC).click()
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.START_RECORDING)
        RecorderE2eHarness.setSearchQuery(device, "Budget review")
        assertTrue(
            "newly saved transcript did not match in-app search",
            RecorderE2eHarness.pollUntil { device.findObject(By.text(seeded.title)) != null },
        )
        RecorderE2eHarness.clearSearchViaCloseButton(device)

        // Reopen detail, confirm transcript persisted, then clear back to empty.
        RecorderE2eHarness.openRecording(device, seeded.title)
        RecorderE2eHarness.scrollToText(device, RecorderE2eHarness.RETRANSCRIBE)
        val persistedField =
            device.findObject(
                By.pkg(RecorderE2eHarness.packageName).clazz(RecorderE2eHarness.EDIT_TEXT_CLASS),
            )
        assertNotNull("transcript editor field not found on reopen", persistedField)
        assertEquals("Budget review notes", requireNotNull(persistedField).text)

        persistedField.click()
        persistedField.setText("")
        RecorderE2eHarness.clickText(device, RecorderE2eHarness.SAVE)
        assertTrue(
            "clearing transcript did not restore Transcribe button",
            RecorderE2eHarness.pollUntil {
                device.findObject(By.text(RecorderE2eHarness.SAVE)) == null &&
                    device.findObject(By.text(RecorderE2eHarness.TRANSCRIBE)) != null
            },
        )
        assertEquals(
            "cleared transcript should persist as empty string",
            "",
            runBlocking { RecorderE2eHarness.repository().getById(seeded.id)?.transcript },
        )
    }

    @Test
    fun renameDialog_blankDisablesSave_cancelPreserves_confirmSanitizesAndPersists() {
        val seeded =
            RecorderE2eHarness.seedRecording(
                title = "Original Memo",
                createdAt = RecorderE2eHarness.FIXED_TIME_NEWER,
                durationMs = 3_000L,
                fileName = "seed-rename.wav",
                writePlayableAudio = true,
            )

        val device = RecorderE2eHarness.launchRecorder()
        RecorderE2eHarness.openRecording(device, seeded.title)

        // Open Rename dialog -> blank/whitespace title disables Save.
        RecorderE2eHarness.clickText(device, RecorderE2eHarness.RENAME)
        val edit = RecorderE2eHarness.findEditTextInDialog(device, RecorderE2eHarness.RENAME_TITLE)
        edit.click()
        edit.setText("   ")
        SystemClock.sleep(RecorderE2eHarness.CLICK_SETTLE_MS)
        val saveButton =
            RecorderE2eHarness.findInDialog(
                device,
                RecorderE2eHarness.RENAME_TITLE,
                RecorderE2eHarness.SAVE,
            )
        assertFalse(
            "Save button must be disabled for whitespace-only title",
            RecorderE2eHarness.isNodeOrClickableAncestorEnabled(saveButton),
        )
        saveButton.click()
        SystemClock.sleep(RecorderE2eHarness.CLICK_SETTLE_MS)
        assertNotNull(
            "Rename dialog must stay open when disabled Save is tapped",
            device.findObject(By.text(RecorderE2eHarness.RENAME_TITLE)),
        )

        // Enter a new title and Cancel -> original title is preserved.
        val editBeforeCancel = RecorderE2eHarness.findEditTextInDialog(device, RecorderE2eHarness.RENAME_TITLE)
        editBeforeCancel.click()
        editBeforeCancel.setText("Discarded Memo Title")
        RecorderE2eHarness.clickDialogButton(device, RecorderE2eHarness.RENAME_TITLE, RecorderE2eHarness.CANCEL)
        assertTrue(
            "Rename dialog did not close on Cancel",
            RecorderE2eHarness.pollUntil(RecorderE2eHarness.SHORT_TIMEOUT_MS, RecorderE2eHarness.FAST_POLL_MS) {
                device.findObject(By.text(RecorderE2eHarness.RENAME_TITLE)) == null
            },
        )
        RecorderE2eHarness.waitText(device, "Original Memo")
        assertEquals("Original Memo", runBlocking { RecorderE2eHarness.repository().getById(seeded.id)?.title })

        // Confirm with extra whitespace -> sanitiseTitle collapses spaces and persists.
        RecorderE2eHarness.renameFromDetail(device, "  Final   Memo  ")
        RecorderE2eHarness.waitText(device, "Final Memo")
        assertEquals("Final Memo", runBlocking { RecorderE2eHarness.repository().getById(seeded.id)?.title })

        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.BACK_DESC).click()
        RecorderE2eHarness.waitText(device, "Final Memo")
        assertNull("old title remained in list after rename", device.findObject(By.text("Original Memo")))
    }

    @Test
    fun deleteDialog_cancelPreserves_confirmRemovesRowDetailAndAudioFile() {
        val seeded =
            RecorderE2eHarness.seedRecording(
                title = "Delete Target",
                createdAt = RecorderE2eHarness.FIXED_TIME_NEWER,
                durationMs = 3_000L,
                fileName = "seed-delete.wav",
                writePlayableAudio = true,
            )
        val audioFile = requireNotNull(RecorderE2eHarness.repository().fileFor(seeded))
        assertTrue("seeded audio file missing before test", audioFile.isFile)

        val device = RecorderE2eHarness.launchRecorder()
        RecorderE2eHarness.openRecording(device, seeded.title)

        // Open Delete dialog, verify confirmation text, then Cancel.
        RecorderE2eHarness.clickText(device, RecorderE2eHarness.DELETE)
        RecorderE2eHarness.waitText(device, RecorderE2eHarness.DELETE_TITLE)
        RecorderE2eHarness.waitText(device, "Delete \"Delete Target\" and its audio file?")
        RecorderE2eHarness.clickDialogButton(device, RecorderE2eHarness.DELETE_TITLE, RecorderE2eHarness.CANCEL)
        assertTrue(
            "Delete dialog did not dismiss on Cancel",
            RecorderE2eHarness.pollUntil(RecorderE2eHarness.SHORT_TIMEOUT_MS, RecorderE2eHarness.FAST_POLL_MS) {
                device.findObject(By.text(RecorderE2eHarness.DELETE_TITLE)) == null
            },
        )
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.SHARE_RECORDING)
        assertTrue("Cancel must not delete audio file", audioFile.isFile)
        assertNotNull(
            "Cancel must not delete Room row",
            runBlocking { RecorderE2eHarness.repository().getById(seeded.id) },
        )

        // Confirm Delete -> pops dialog + detail back to empty list and removes file & row.
        RecorderE2eHarness.deleteRecordingFromDetail(device)
        RecorderE2eHarness.waitText(device, RecorderE2eHarness.NO_RECORDINGS)
        assertNull("deleted recording still listed", device.findObject(By.text(seeded.title)))
        assertFalse("audio file was not deleted on Confirm", audioFile.exists())
        assertNull(
            "Room row still exists after Confirm",
            runBlocking { RecorderE2eHarness.repository().getById(seeded.id) },
        )
    }

    @Test
    fun missingAudioFile_disablesPlayback_andShareFailsGracefully() {
        val seeded =
            RecorderE2eHarness.seedRecording(
                title = "Missing File Memo",
                createdAt = RecorderE2eHarness.FIXED_TIME_NEWER,
                durationMs = 5_000L,
                fileName = "missing-audio-fixture.m4a",
                writePlayableAudio = false,
                sizeBytes = 4_096L,
            )

        val device = RecorderE2eHarness.launchRecorder()
        RecorderE2eHarness.openRecording(device, seeded.title)

        val ready = RecorderE2eHarness.waitForPlayButtonReadyOrFailed(device)
        assertFalse("missing audio file must not report ready to play", ready)
        val play = RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.PLAY_RECORDING)
        val slider = RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.PLAYBACK_POSITION)
        assertFalse(
            "Play button must stay disabled when file is missing",
            RecorderE2eHarness.isNodeOrClickableAncestorEnabled(play),
        )
        assertFalse(
            "Seek slider must stay disabled when file is missing",
            RecorderE2eHarness.isNodeOrClickableAncestorEnabled(slider),
        )

        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.SHARE_RECORDING).click()
        RecorderE2eHarness.waitText(device, RecorderE2eHarness.SHARE_FAILED)
        assertEquals(RecorderE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun shareRecording_validFile_audioOnlyIntentExcludesTranscript() {
        val privateTranscript = "PRIVATE_TRANSCRIPT_NEVER_SHARED"
        val seeded =
            RecorderE2eHarness.seedRecording(
                title = "Shareable Memo",
                createdAt = RecorderE2eHarness.FIXED_TIME_NEWER,
                durationMs = 3_000L,
                fileName = "seed-share.wav",
                transcript = privateTranscript,
                writePlayableAudio = true,
            )
        val file = requireNotNull(RecorderE2eHarness.repository().fileFor(seeded))

        // Verify audio-only FileProvider intent never leaks the private transcript.
        val intent = shareRecordingIntent(RecorderE2eHarness.targetContext, seeded, file)
        assertNotNull("shareRecordingIntent returned null for valid recording file", intent)
        val shareIntent = requireNotNull(intent)
        assertEquals(Intent.ACTION_SEND, shareIntent.action)
        assertEquals("audio/mp4", shareIntent.type)
        assertEquals(seeded.title, shareIntent.getStringExtra(Intent.EXTRA_SUBJECT))
        assertNull("share intent must never carry EXTRA_TEXT", shareIntent.getStringExtra(Intent.EXTRA_TEXT))
        assertTrue(
            "share intent must grant read URI permission",
            shareIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0,
        )
        assertNotNull("share intent must attach clipData", shareIntent.clipData)
        val extras = shareIntent.extras
        if (extras != null) {
            for (key in extras.keySet()) {
                assertFalse(
                    "private transcript leaked in intent extra $key",
                    extras.getString(key).orEmpty().contains(privateTranscript),
                )
            }
        }
        val clipLabel =
            shareIntent.clipData
                ?.description
                ?.label
                ?.toString()
                .orEmpty()
        assertFalse(
            "private transcript leaked in clipData label",
            clipLabel.contains(privateTranscript),
        )

        // Tap Share in UI and recover cleanly back to Recorder if a system chooser opened.
        val device = RecorderE2eHarness.launchRecorder()
        RecorderE2eHarness.openRecording(device, seeded.title)
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.SHARE_RECORDING).click()
        SystemClock.sleep(SHARE_SETTLE_MS)
        if (device.currentPackageName != RecorderE2eHarness.packageName) {
            device.pressBack()
            RecorderE2eHarness.pollUntil(RecorderE2eHarness.SHORT_TIMEOUT_MS, RecorderE2eHarness.FAST_POLL_MS) {
                device.currentPackageName == RecorderE2eHarness.packageName
            }
            if (device.currentPackageName != RecorderE2eHarness.packageName) {
                RecorderE2eHarness.bringRecorderToFront(device)
            }
        }
        assertEquals(RecorderE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun recordingDeletedWhileViewingDetail_showsRecordingNotFoundAndBackReturnsToList() {
        val seeded =
            RecorderE2eHarness.seedRecording(
                title = "Vanishing Memo",
                createdAt = RecorderE2eHarness.FIXED_TIME_NEWER,
                durationMs = 3_000L,
                fileName = "seed-vanish.wav",
                writePlayableAudio = true,
            )

        val device = RecorderE2eHarness.launchRecorder()
        RecorderE2eHarness.openRecording(device, seeded.title)

        // Remove the row underneath the open detail screen -> RecordingDetailScreen renders Recording not found.
        runBlocking { RecorderE2eHarness.repository().delete(seeded.id) }
        RecorderE2eHarness.waitText(device, RecorderE2eHarness.RECORDING_NOT_FOUND)

        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.BACK_DESC).click()
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.START_RECORDING)
        RecorderE2eHarness.waitText(device, RecorderE2eHarness.NO_RECORDINGS)
    }

    @Test
    fun multipleTakes_newestAppearsFirst_andProducesValidM4aAudio() {
        val device = RecorderE2eHarness.launchRecorder()

        // First live take -> rename so the second take is unambiguous.
        RecorderE2eHarness.recordTake(device, durationMs = LIVE_TAKE_MS)
        assertTrue(
            "first take did not appear in list",
            RecorderE2eHarness.pollUntil {
                device.findObjects(By.textContains(RecorderE2eHarness.RECORDING_PREFIX)).isNotEmpty()
            },
        )
        device.findObjects(By.textContains(RecorderE2eHarness.RECORDING_PREFIX)).first().click()
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.SHARE_RECORDING)
        RecorderE2eHarness.renameFromDetail(device, FIRST_TAKE_TITLE)
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.BACK_DESC).click()
        RecorderE2eHarness.waitText(device, FIRST_TAKE_TITLE)

        // Second live take -> appears above First Take and writes valid M4A audio.
        RecorderE2eHarness.recordTake(device, durationMs = LIVE_TAKE_MS)
        assertTrue(
            "second take did not appear in list",
            RecorderE2eHarness.pollUntil {
                device.findObjects(By.textContains(RecorderE2eHarness.RECORDING_PREFIX)).isNotEmpty()
            },
        )
        val newestRow = device.findObjects(By.textContains(RecorderE2eHarness.RECORDING_PREFIX)).first()
        val firstRow = RecorderE2eHarness.waitText(device, FIRST_TAKE_TITLE)
        assertTrue(
            "newest live take should appear above earlier take",
            newestRow.visibleBounds.top < firstRow.visibleBounds.top,
        )

        val allRows = runBlocking { RecorderE2eHarness.repository().getAll() }
        assertEquals("expected two saved recordings in Room", 2, allRows.size)
        val newestFile = requireNotNull(RecorderE2eHarness.repository().fileFor(allRows.first()))
        assertTrue("expected .m4a file: ${newestFile.name}", newestFile.name.endsWith(".m4a"))
        RecorderE2eHarness.assertAudioTrackPresent(newestFile)
    }

    private companion object {
        private const val SEEK_FORWARD_FRACTION = 0.60
        private const val SEEK_START_FRACTION = 0.02
        private const val SHARE_SETTLE_MS = 1_000L
        private const val LIVE_TAKE_MS = 1_800L
        private const val FIRST_TAKE_TITLE = "First Recorded Take"
    }
}
