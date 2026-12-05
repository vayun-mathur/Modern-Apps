package com.vayunmathur.camera.domain

import com.vayunmathur.library.wearlink.camera.WearCameraOp
import com.vayunmathur.library.wearlink.camera.WearCameraProtocol
import com.vayunmathur.library.wearlink.camera.WearCameraState
import com.vayunmathur.library.wearlink.camera.WearOpKind

/**
 * Pure watch-experience state machine (owner spec 2026-12-05): the watch
 * has exactly two screens. While the phone Camera app is not open it shows
 * a single "Open in phone" button; once the phone app is open it shows
 * only the streamed viewfinder and one small capture button whose theme
 * follows the mode selected on the phone. No other watch controls exist,
 * so there is nothing else to decide here. All functions are pure so the
 * transitions are unit-tested without a watch, a phone, or a camera.
 */

/** The two watch screens; screen changes travel through `WearRoute`. */
enum class WearWatchScreen {
    /** Single filled "Open in phone" button (phone Camera app not open). */
    OpenOnPhone,

    /** Streamed viewfinder + the one mode-themed capture button. */
    Viewfinder,
}

/**
 * The screen for the mirrored truth: the viewfinder exists only while the
 * conduit link is up AND the phone reports its Camera app open. A dropped
 * link, a closed phone app, or state from an older phone (which never
 * publishes `phoneOpen`) all fall back to the open-on-phone button.
 */
fun wearWatchScreen(
    linkConnected: Boolean,
    state: WearCameraState,
): WearWatchScreen = if (linkConnected && state.phoneOpen) WearWatchScreen.Viewfinder else WearWatchScreen.OpenOnPhone

/** How the capture button looks: decided by the phone's mode, never by the watch. */
enum class WearCaptureTheme {
    /** Still modes (PHOTO and any non-video mode): the phone's primary theme. */
    Photo,

    /** PORTRAIT: the phone's secondary theme (a still, but not plain photo). */
    Portrait,

    /** Video-like modes, not yet recording: record theme. */
    Video,

    /** Any mode while recording: stop theme (recording wins over mode). */
    Recording,
}

/** Everything the watch capture button renders, derived from the phone's mirrored state. */
data class WearCaptureButtonSpec(
    val theme: WearCaptureTheme,
    /** The phone's mode name, shown on/near the button so the mode is legible. */
    val modeLabel: String,
    /** True when tapping toggles a recording rather than taking a still. */
    val togglesRecording: Boolean,
)

/**
 * The capture button's spec for [state]: recording wins first, then
 * video-like modes ([WearCameraProtocol.VIDEO_MODES]), then PORTRAIT,
 * then every other mode as a plain still. Unknown/future phone modes are
 * stills — the phone executes the capture in whatever mode it is in.
 */
fun wearCaptureButtonSpec(state: WearCameraState): WearCaptureButtonSpec =
    when {
        state.recording -> WearCaptureButtonSpec(WearCaptureTheme.Recording, state.mode, togglesRecording = true)
        state.mode in WearCameraProtocol.VIDEO_MODES ->
            WearCaptureButtonSpec(WearCaptureTheme.Video, state.mode, togglesRecording = true)
        state.mode == "PORTRAIT" ->
            WearCaptureButtonSpec(
                WearCaptureTheme.Portrait,
                state.mode,
                togglesRecording = false,
            )
        else -> WearCaptureButtonSpec(WearCaptureTheme.Photo, state.mode, togglesRecording = false)
    }

/**
 * The capture handoff for one tap of the watch capture button: a recording
 * toggle for video-like modes (and while recording), a shutter for still
 * modes. The phone executes it in its current mode (`takePhoto` /
 * `toggleRecording` behind `WearCameraControls`), so the watch never
 * picks a mode — it only asks for a capture in the phone's mode.
 */
fun wearCaptureOp(state: WearCameraState): WearCameraOp =
    if (wearCaptureButtonSpec(state).togglesRecording) {
        WearCameraOp(WearOpKind.RECORD_TOGGLE)
    } else {
        WearCameraOp(WearOpKind.SHUTTER)
    }

/** The open-on-phone handoff sent by the watch's single button. */
fun wearOpenOnPhoneOp(): WearCameraOp = WearCameraOp(WearOpKind.OPEN_ON_PHONE)

/**
 * Phone-side launch decision for an [WearOpKind.OPEN_ON_PHONE] handoff:
 * launch only when the Camera app is not already open, so a duplicate or
 * replayed handoff never relaunches over a live camera. Pure so the
 * phone's launch policy is unit-tested without an activity.
 */
fun wearOpenOnPhoneShouldLaunch(
    phoneOpen: Boolean,
    kind: WearOpKind,
): Boolean = kind == WearOpKind.OPEN_ON_PHONE && !phoneOpen
