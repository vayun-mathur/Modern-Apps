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
            wearWatchScreen(linkConnected = true, state = WearCameraState(phoneOpen = false)),
        )
        assertEquals(
            WearWatchScreen.OpenOnPhone,
            wearWatchScreen(linkConnected = true, state = WearCameraState()),
        )
    }

    @Test
    fun phoneOpenShowsViewfinderAndCaptureOnly() {
        assertEquals(
            WearWatchScreen.Viewfinder,
            wearWatchScreen(linkConnected = true, state = WearCameraState(phoneOpen = true)),
        )
    }

    @Test
    fun linkDownReturnsToOpenOnPhoneEvenIfPhoneWasOpen() {
        // Phone closing (or the link dropping) returns the watch to the
        // single button: a stale phoneOpen can never hold the viewfinder.
        assertEquals(
            WearWatchScreen.OpenOnPhone,
            wearWatchScreen(linkConnected = false, state = WearCameraState(phoneOpen = true)),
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
}
