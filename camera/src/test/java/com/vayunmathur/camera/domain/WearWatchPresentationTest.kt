package com.vayunmathur.camera.domain

import com.vayunmathur.library.wearlink.camera.WearCameraOp
import com.vayunmathur.library.wearlink.camera.WearCameraState
import com.vayunmathur.library.wearlink.camera.WearOpKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WearWatchPresentationTest {
    @Test
    fun phoneClosedShowsOpenOnPhoneButton() {
        // Link up but the phone app is closed (the default state, which is
        // also what an older phone publishes): only the button.
        assertEquals(
            WearWatchScreen.OpenOnPhone,
            wearWatchScreen(
                linkConnected = true,
                state = WearCameraState(phoneOpen = false),
                hasLiveFrame = false,
                frameAgeMillis = null,
                awaitingAgeMillis = null,
            ),
        )
        assertEquals(
            WearWatchScreen.OpenOnPhone,
            wearWatchScreen(
                linkConnected = true,
                state = WearCameraState(),
                hasLiveFrame = false,
                frameAgeMillis = null,
                awaitingAgeMillis = null,
            ),
        )
    }

    @Test
    fun phoneOpenShowsViewfinderAndCaptureOnly() {
        assertEquals(
            WearWatchScreen.Viewfinder,
            wearWatchScreen(
                linkConnected = true,
                state = WearCameraState(phoneOpen = true),
                hasLiveFrame = true,
                frameAgeMillis = 100L,
                awaitingAgeMillis = null,
            ),
        )
    }

    @Test
    fun linkDownReturnsToOpenOnPhoneEvenIfPhoneWasOpen() {
        // Phone closing (or the link dropping) returns the watch to the
        // single button: a stale phoneOpen can never hold the viewfinder.
        assertEquals(
            WearWatchScreen.OpenOnPhone,
            wearWatchScreen(
                linkConnected = false,
                state = WearCameraState(phoneOpen = true),
                hasLiveFrame = true,
                frameAgeMillis = 0L,
                awaitingAgeMillis = null,
            ),
        )
    }


    @Test
    fun firstFrameStillDueShowsViewfinderWithoutWaitingState() {
        // Phone just opened and the stream was just requested: the brief
        // window before the first frame is the viewfinder, not a wait.
        assertEquals(
            WearWatchScreen.Viewfinder,
            wearWatchScreen(
                linkConnected = true,
                state = WearCameraState(phoneOpen = true, previewStreaming = true),
                hasLiveFrame = false,
                frameAgeMillis = null,
                awaitingAgeMillis = WEAR_VIEWFINDER_FRAME_TIMEOUT_MS,
            ),
        )
    }

    @Test
    fun stalePhoneOpenWithoutFramesFallsBackToOpenOnPhone() {
        // A replayed phoneOpen (dead phone, lost preview request) with
        // mode state present (not recording) and no frame past the window
        // must not hold the viewfinder: the user gets the open button again.
        val stale = WearCameraState(phoneOpen = true, mode = "VIDEO", recording = false, previewStreaming = true)
        assertEquals(
            WearWatchScreen.OpenOnPhone,
            wearWatchScreen(
                linkConnected = true,
                state = stale,
                hasLiveFrame = false,
                frameAgeMillis = null,
                awaitingAgeMillis = WEAR_VIEWFINDER_FRAME_TIMEOUT_MS + 1L,
            ),
        )
        // Never started waiting (no session window at all) is also the button.
        assertEquals(
            WearWatchScreen.OpenOnPhone,
            wearWatchScreen(
                linkConnected = true,
                state = stale,
                hasLiveFrame = false,
                frameAgeMillis = null,
                awaitingAgeMillis = null,
            ),
        )
    }

    @Test
    fun recordingKeepsViewfinderEvenWhenFramesStallOrAreAbsent() {
        val recording = WearCameraState(phoneOpen = true, mode = "VIDEO", recording = true, previewStreaming = true)
        // Even with no frame past timeout or a stalled frame, the Stop button
        // must stay reachable while linked and phoneOpen.
        assertEquals(
            WearWatchScreen.Viewfinder,
            wearWatchScreen(
                linkConnected = true,
                state = recording,
                hasLiveFrame = false,
                frameAgeMillis = null,
                awaitingAgeMillis = WEAR_VIEWFINDER_FRAME_TIMEOUT_MS + 5_000L,
            ),
        )
        assertEquals(
            WearWatchScreen.Viewfinder,
            wearWatchScreen(
                linkConnected = true,
                state = recording,
                hasLiveFrame = true,
                frameAgeMillis = WEAR_VIEWFINDER_FRAME_TIMEOUT_MS + 5_000L,
                awaitingAgeMillis = null,
            ),
        )
        assertEquals(
            WearWatchScreen.Viewfinder,
            wearWatchScreen(
                linkConnected = true,
                state = recording.copy(mode = "SLOW_MO"),
                hasLiveFrame = false,
                frameAgeMillis = null,
                awaitingAgeMillis = null,
            ),
        )
        // Disconnected or phone closed still falls back to OpenOnPhone.
        assertEquals(
            WearWatchScreen.OpenOnPhone,
            wearWatchScreen(
                linkConnected = false,
                state = recording,
                hasLiveFrame = false,
                frameAgeMillis = null,
                awaitingAgeMillis = null,
            ),
        )
        assertEquals(
            WearWatchScreen.OpenOnPhone,
            wearWatchScreen(
                linkConnected = true,
                state = recording.copy(phoneOpen = false),
                hasLiveFrame = false,
                frameAgeMillis = null,
                awaitingAgeMillis = null,
            ),
        )
    }

    @Test
    fun stalledStreamWithFrozenFrameTimingFallsBack() {
        // A held frame older than the window is no longer live.
        assertEquals(
            WearWatchScreen.OpenOnPhone,
            wearWatchScreen(
                linkConnected = true,
                state = WearCameraState(phoneOpen = true, previewStreaming = true),
                hasLiveFrame = true,
                frameAgeMillis = WEAR_VIEWFINDER_FRAME_TIMEOUT_MS + 1L,
                awaitingAgeMillis = null,
            ),
        )
        assertEquals(
            WearWatchScreen.Viewfinder,
            wearWatchScreen(
                linkConnected = true,
                state = WearCameraState(phoneOpen = true, previewStreaming = true),
                hasLiveFrame = true,
                frameAgeMillis = WEAR_VIEWFINDER_FRAME_TIMEOUT_MS,
                awaitingAgeMillis = null,
            ),
        )
    }

    @Test
    fun linkReconnectReplayGetsFreshWindowThenTimesOut() {
        // Conduit replay on registration: cached phoneOpen arrives with
        // the link. It earns one short window for frames; if none come
        // (the replay was from a dead phone) it falls back, and a later
        // real frame would route straight back to the viewfinder.
        val replayed = WearCameraState(phoneOpen = true)
        assertEquals(
            WearWatchScreen.OpenOnPhone,
            wearWatchScreen(
                linkConnected = false,
                state = replayed,
                hasLiveFrame = false,
                frameAgeMillis = null,
                awaitingAgeMillis = 0L,
            ),
        )
        assertEquals(
            WearWatchScreen.Viewfinder,
            wearWatchScreen(
                linkConnected = true,
                state = replayed,
                hasLiveFrame = false,
                frameAgeMillis = null,
                awaitingAgeMillis = 0L,
            ),
        )
        assertEquals(
            WearWatchScreen.OpenOnPhone,
            wearWatchScreen(
                linkConnected = true,
                state = replayed,
                hasLiveFrame = false,
                frameAgeMillis = null,
                awaitingAgeMillis = WEAR_VIEWFINDER_FRAME_TIMEOUT_MS + 1L,
            ),
        )
    }

    @Test
    fun captureThemeFollowsPhoneMode() {
        assertEquals(
            WearCaptureTheme.Photo,
            wearCaptureButtonSpec(WearCameraState(mode = "PHOTO")).theme,
        )
        assertEquals(
            WearCaptureTheme.Portrait,
            wearCaptureButtonSpec(WearCameraState(mode = "PORTRAIT")).theme,
        )
        for (mode in listOf("VIDEO", "TIMELAPSE", "CINEMATIC", "SLOW_MO")) {
            assertEquals(WearCaptureTheme.Video, wearCaptureButtonSpec(WearCameraState(mode = mode)).theme, mode)
            assertTrue(wearCaptureButtonSpec(WearCameraState(mode = mode)).togglesRecording, mode)
        }
        // Panorama/photosphere are phone-guided stills: photo theme, shutter op.
        assertEquals(
            WearCaptureTheme.Photo,
            wearCaptureButtonSpec(WearCameraState(mode = "PANORAMA")).theme,
        )
        // An unknown future phone mode is still captured as a still.
        assertEquals(
            WearCaptureTheme.Photo,
            wearCaptureButtonSpec(WearCameraState(mode = "FUTURE_MODE")).theme,
        )
    }

    @Test
    fun recordingWinsOverModeForThemeAndOp() {
        val recording = WearCameraState(mode = "VIDEO", recording = true)
        assertEquals(WearCaptureTheme.Recording, wearCaptureButtonSpec(recording).theme)
        assertEquals(WearCameraOp(WearOpKind.RECORD_TOGGLE), wearCaptureOp(recording))
    }

    @Test
    fun captureOpEmissionMatchesMode() {
        assertEquals(
            WearCameraOp(WearOpKind.SHUTTER),
            wearCaptureOp(WearCameraState(mode = "PHOTO")),
        )
        assertEquals(
            WearCameraOp(WearOpKind.SHUTTER),
            wearCaptureOp(WearCameraState(mode = "PORTRAIT")),
        )
        assertEquals(
            WearCameraOp(WearOpKind.RECORD_TOGGLE),
            wearCaptureOp(WearCameraState(mode = "VIDEO")),
        )
    }

    @Test
    fun openOnPhoneHandoffAndLaunchDecision() {
        assertEquals(WearCameraOp(WearOpKind.OPEN_ON_PHONE), wearOpenOnPhoneOp())
        // Closed phone: the handoff launches Camera. Already open: a
        // duplicate/replayed handoff is a no-op, never a relaunch.
        assertTrue(wearOpenOnPhoneShouldLaunch(phoneOpen = false, kind = WearOpKind.OPEN_ON_PHONE))
        assertFalse(wearOpenOnPhoneShouldLaunch(phoneOpen = true, kind = WearOpKind.OPEN_ON_PHONE))
        assertFalse(wearOpenOnPhoneShouldLaunch(phoneOpen = false, kind = WearOpKind.SHUTTER))
    }

    @Test
    fun swipeTargetSwitchesAcrossPortraitPhotoAndVideo() {
        assertEquals(listOf(WEAR_MODE_PORTRAIT, WEAR_MODE_PHOTO, WEAR_MODE_VIDEO), WEAR_SWIPER_MODES)

        // Portrait <-> Photo <-> Video.
        assertEquals(null, wearSwipeTargetMode(WearCameraState(mode = "PORTRAIT"), swipeLeft = false))
        assertEquals(WEAR_MODE_PHOTO, wearSwipeTargetMode(WearCameraState(mode = "PORTRAIT"), swipeLeft = true))
        assertEquals(WEAR_MODE_PORTRAIT, wearSwipeTargetMode(WearCameraState(mode = "PHOTO"), swipeLeft = false))
        assertEquals(WEAR_MODE_VIDEO, wearSwipeTargetMode(WearCameraState(mode = "PHOTO"), swipeLeft = true))
        assertEquals(WEAR_MODE_PHOTO, wearSwipeTargetMode(WearCameraState(mode = "VIDEO"), swipeLeft = false))
        assertEquals(null, wearSwipeTargetMode(WearCameraState(mode = "VIDEO"), swipeLeft = true))

        // Any other phone mode snaps cleanly back to Photo.
        for (otherMode in listOf("SLOW_MO", "TIMELAPSE", "CINEMATIC", "PANORAMA", "PHOTOSPHERE")) {
            assertEquals(WEAR_MODE_PHOTO, wearSwipeTargetMode(WearCameraState(mode = otherMode), swipeLeft = true))
            assertEquals(WEAR_MODE_PHOTO, wearSwipeTargetMode(WearCameraState(mode = otherMode), swipeLeft = false))
        }

        // Disabled while recording or capturing.
        assertEquals(null, wearSwipeTargetMode(WearCameraState(mode = "VIDEO", recording = true), swipeLeft = false))
        assertEquals(null, wearSwipeTargetMode(WearCameraState(mode = "PHOTO", capturing = true), swipeLeft = true))
        assertEquals(null, wearSwipeTargetMode(WearCameraState(mode = "PORTRAIT", capturing = true), swipeLeft = true))

        assertEquals(WearCameraOp(WearOpKind.SET_MODE, mode = "PORTRAIT"), wearSetModeOp(WEAR_MODE_PORTRAIT))
        assertEquals(WearCameraOp(WearOpKind.SET_MODE, mode = "PHOTO"), wearSetModeOp(WEAR_MODE_PHOTO))
        assertEquals(WearCameraOp(WearOpKind.SET_MODE, mode = "VIDEO"), wearSetModeOp(WEAR_MODE_VIDEO))
    }

    @Test
    fun entryResetToPhotoOnlyWhenConnectedOpenIdleAndNotPhoto() {
        assertFalse(
            wearShouldResetToPhotoOnEntry(
                linkConnected = true,
                state = WearCameraState(phoneOpen = true, mode = "PHOTO"),
            ),
        )
        assertTrue(
            wearShouldResetToPhotoOnEntry(
                linkConnected = true,
                state = WearCameraState(phoneOpen = true, mode = "PORTRAIT"),
            ),
        )
        assertTrue(
            wearShouldResetToPhotoOnEntry(
                linkConnected = true,
                state = WearCameraState(phoneOpen = true, mode = "VIDEO"),
            ),
        )
        assertTrue(
            wearShouldResetToPhotoOnEntry(
                linkConnected = true,
                state = WearCameraState(phoneOpen = true, mode = "SLOW_MO"),
            ),
        )

        // Never interrupt recording or capture, or send ops while disconnected/closed.
        assertFalse(
            wearShouldResetToPhotoOnEntry(
                linkConnected = true,
                state = WearCameraState(phoneOpen = true, mode = "VIDEO", recording = true),
            ),
        )
        assertFalse(
            wearShouldResetToPhotoOnEntry(
                linkConnected = true,
                state = WearCameraState(phoneOpen = true, mode = "PORTRAIT", capturing = true),
            ),
        )
        assertFalse(
            wearShouldResetToPhotoOnEntry(
                linkConnected = false,
                state = WearCameraState(phoneOpen = true, mode = "VIDEO"),
            ),
        )
        assertFalse(
            wearShouldResetToPhotoOnEntry(
                linkConnected = true,
                state = WearCameraState(phoneOpen = false, mode = "VIDEO"),
            ),
        )
    }

    @Test
    fun effectiveStateAppliesPendingModeUntilRecordingOrCapturing() {
        val photo = WearCameraState(mode = "PHOTO")
        assertEquals("PHOTO", wearEffectiveState(photo, pendingMode = null).mode)
        assertEquals("PORTRAIT", wearEffectiveState(photo, pendingMode = WEAR_MODE_PORTRAIT).mode)
        assertEquals("VIDEO", wearEffectiveState(photo, pendingMode = WEAR_MODE_VIDEO).mode)
        val recordingVideo = photo.copy(mode = "VIDEO", recording = true)
        assertEquals("VIDEO", wearEffectiveState(recordingVideo, pendingMode = WEAR_MODE_PHOTO).mode)
        assertEquals("PHOTO", wearEffectiveState(photo.copy(capturing = true), pendingMode = WEAR_MODE_VIDEO).mode)
    }
}
