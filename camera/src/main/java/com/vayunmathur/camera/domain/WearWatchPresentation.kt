package com.vayunmathur.camera.domain

import com.vayunmathur.library.wearlink.camera.WearCameraOp
import com.vayunmathur.library.wearlink.camera.WearCameraProtocol
import com.vayunmathur.library.wearlink.camera.WearCameraState
import com.vayunmathur.library.wearlink.camera.WearOpKind

/**
 * Pure watch-experience state machine: the watch has two screens. While
 * the phone Camera app is not open it shows a single "Open in phone"
 * button; once the phone app is open it shows the streamed viewfinder, a
 * compact Portrait/Photo/Video mode indicator (switched by horizontal swipe,
 * always starting in Photo), and one small capture button whose theme follows
 * the active mode. All functions are pure so the transitions are unit-tested
 * without a watch, a phone, or a camera.
 */

/** Canonical mode wire names the watch may swipe between, in left-to-right order. */
const val WEAR_MODE_PORTRAIT: String = "PORTRAIT"
const val WEAR_MODE_PHOTO: String = "PHOTO"
const val WEAR_MODE_VIDEO: String = "VIDEO"

/** Ordered modes offered by the watch viewfinder swiper (Portrait left of Photo, Video right of Photo). */
val WEAR_SWIPER_MODES: List<String> = listOf(WEAR_MODE_PORTRAIT, WEAR_MODE_PHOTO, WEAR_MODE_VIDEO)

/** The two watch screens; screen changes travel through `WearRoute`. */
enum class WearWatchScreen {
    /** Single filled "Open in phone" button (phone Camera app not open). */
    OpenOnPhone,

    /** Streamed viewfinder + the one mode-themed capture button. */
    Viewfinder,
}

/**
 * How long the watch may sit in the viewfinder without a live frame before
 * it falls back to the open-on-phone button. At the stream's 2–8 fps a
 * frame is due every 125–500 ms and camera/link start-up is well under a
 * second, so three seconds without a frame means the stream is not
 * coming — a replayed `phoneOpen` from a dead phone, a lost preview
 * request, or a restarted phone sequence — not a slow first frame.
 */
const val WEAR_VIEWFINDER_FRAME_TIMEOUT_MS: Long = 3_000L

/**
 * The screen for the mirrored truth plus frame liveness: the viewfinder
 * exists only while the conduit link is up, the phone reports its Camera
 * app open, AND frames are actually arriving (or are still due within
 * [WEAR_VIEWFINDER_FRAME_TIMEOUT_MS]). A dropped link, a closed phone
 * app, state from an older phone (which never publishes `phoneOpen`), a
 * stale/replayed `phoneOpen` whose stream never starts, and a stream
 * that stalls all fall back to the open-on-phone button — the watch has
 * no resting "waiting for the viewfinder" state.
 *
 * @param hasLiveFrame a decoded preview frame is currently held.
 * @param frameAgeMillis age of that frame; ignored without one.
 * @param awaitingAgeMillis how long the watch has been waiting for the
 * first frame of this open-phone session; null when not waiting.
 */
fun wearWatchScreen(
    linkConnected: Boolean,
    state: WearCameraState,
    hasLiveFrame: Boolean,
    frameAgeMillis: Long?,
    awaitingAgeMillis: Long?,
): WearWatchScreen {
    if (!linkConnected || !state.phoneOpen) return WearWatchScreen.OpenOnPhone
    // Never yank the Stop button away mid-recording if preview frames briefly pause.
    if (state.recording) return WearWatchScreen.Viewfinder
    return when {
        hasLiveFrame ->
            if (frameAgeMillis != null && frameAgeMillis > WEAR_VIEWFINDER_FRAME_TIMEOUT_MS) {
                WearWatchScreen.OpenOnPhone
            } else {
                WearWatchScreen.Viewfinder
            }
        awaitingAgeMillis != null && awaitingAgeMillis <= WEAR_VIEWFINDER_FRAME_TIMEOUT_MS ->
            WearWatchScreen.Viewfinder
        else -> WearWatchScreen.OpenOnPhone
    }
}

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
        state.mode == WEAR_MODE_PORTRAIT ->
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

/** The mode-switch op sent when the watch swipes or resets mode. */
fun wearSetModeOp(mode: String): WearCameraOp = WearCameraOp(WearOpKind.SET_MODE, mode = mode)

/**
 * Whether entering the watch viewfinder should reset the phone to
 * [WEAR_MODE_PHOTO] so the watch swiper always starts in Photo mode.
 * Returns true only when the link is up, the phone camera is open, the
 * phone is not already in Photo, and no recording or capture is in progress.
 */
fun wearShouldResetToPhotoOnEntry(
    linkConnected: Boolean,
    state: WearCameraState,
): Boolean =
    linkConnected &&
        state.phoneOpen &&
        !state.recording &&
        !state.capturing &&
        state.mode != WEAR_MODE_PHOTO

/**
 * Target mode for a horizontal swipe on the watch viewfinder across
 * [WEAR_SWIPER_MODES] (`[PORTRAIT, PHOTO, VIDEO]`):
 * - Swiping left (`deltaX < 0`) moves right: `PORTRAIT -> PHOTO -> VIDEO`.
 * - Swiping right (`deltaX > 0`) moves left: `VIDEO -> PHOTO -> PORTRAIT`.
 *
 * Returns null while recording or capturing, when swiping left while already
 * in Video, or when swiping right while already in Portrait (leaving the
 * rightward gesture unconsumed so Wear OS swipe-to-dismiss works naturally).
 * If the phone is currently in any mode outside [WEAR_SWIPER_MODES] (e.g.
 * Slo-Mo or Panorama), either swipe snaps cleanly to [WEAR_MODE_PHOTO].
 */
fun wearSwipeTargetMode(
    state: WearCameraState,
    swipeLeft: Boolean,
): String? {
    if (state.recording || state.capturing) return null
    val index = WEAR_SWIPER_MODES.indexOf(state.mode)
    if (index < 0) return WEAR_MODE_PHOTO
    val nextIndex = if (swipeLeft) index + 1 else index - 1
    return WEAR_SWIPER_MODES.getOrNull(nextIndex)
}

/**
 * Applies an optimistic watch-selected [pendingMode] onto the mirrored
 * phone [state] for immediate visual/capture feedback until the phone
 * confirms the mode switch. Recording or capture in progress always wins
 * over any optimistic override.
 */
fun wearEffectiveState(
    state: WearCameraState,
    pendingMode: String?,
): WearCameraState =
    if (pendingMode == null || state.recording || state.capturing) {
        state
    } else {
        state.copy(mode = pendingMode)
    }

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
