package com.vayunmathur.communicate.ui.call

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.call.InAppCallRegistry
import com.vayunmathur.communicate.data.call.InAppCallState
import com.vayunmathur.library.ui.IconCallEnd
import com.vayunmathur.library.ui.IconCameraOff
import com.vayunmathur.library.ui.IconDialpad
import com.vayunmathur.library.ui.IconFlipCamera
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.IconMicOff
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconScreenShare
import com.vayunmathur.library.ui.IconVideoCamera
import com.vayunmathur.library.ui.IconVolumeUp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing

/**
 * In-call controls, drawn from [CallCapabilities]: only what the line supports appears. Hang up is the
 * largest and the only destructive colour, so it reads as the primary action.
 */
@Composable
internal fun OngoingControls(
    state: InAppCallState,
    keypadShown: Boolean,
    onToggleKeypad: () -> Unit,
    onToggleScreenShare: () -> Unit,
    onToggleVideo: () -> Unit = { InAppCallRegistry.toggleVideo() },
) {
    val caps = state.capabilities
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            if (caps.mute) {
                CallToggle(
                    label = stringResource(R.string.call_mute),
                    active = state.muted,
                    onClick = { InAppCallRegistry.toggleMuted() },
                ) { tint -> if (state.muted) IconMicOff(tint = tint) else IconMic(tint = tint) }
            }
            // Speaker and camera-flip share one slot: sending video forces hands-free, so the speaker
            // control is meaningless then and flip only applies then. Swapping them in place keeps every
            // other control — the video toggle especially — from shifting as video comes on and off.
            if (caps.speaker || caps.video) {
                if (state.localVideoEnabled && !state.screenSharing) {
                    CallToggle(
                        label = stringResource(R.string.call_flip_camera),
                        active = false,
                        onClick = { InAppCallRegistry.flipCamera() },
                        isToggle = false,
                    ) { tint -> IconFlipCamera(tint = tint) }
                } else if (caps.speaker) {
                    CallToggle(
                        label = stringResource(R.string.call_speaker),
                        active = state.speaker,
                        onClick = { InAppCallRegistry.toggleSpeaker() },
                    ) { tint -> IconVolumeUp(tint = tint) }
                }
            }
            if (caps.video) {
                CallToggle(
                    label = stringResource(R.string.call_video),
                    active = state.localVideoEnabled,
                    onClick = onToggleVideo,
                ) { tint ->
                    if (state.localVideoEnabled) IconVideoCamera(tint = tint) else IconCameraOff(tint = tint)
                }
            }
            if (caps.screenShare) {
                CallToggle(
                    label = stringResource(R.string.call_screen_share),
                    active = state.screenSharing,
                    onClick = onToggleScreenShare,
                ) { tint -> IconScreenShare(tint = tint) }
            }
            if (caps.hold) {
                CallToggle(
                    label = stringResource(R.string.call_hold),
                    active = state.held,
                    onClick = { InAppCallRegistry.toggleHeld() },
                ) { tint -> IconPause(tint = tint) }
            }
            if (caps.dtmf) {
                CallToggle(
                    label = stringResource(R.string.call_keypad),
                    active = keypadShown,
                    onClick = onToggleKeypad,
                ) { tint -> IconDialpad(tint = tint) }
            }
        }
        Spacer(Modifier.height(Spacing.xl))
        CallAction(
            label = stringResource(R.string.call_end),
            container = MaterialTheme.colorScheme.error,
            content = MaterialTheme.colorScheme.onError,
            size = PRIMARY_ACTION,
            onClick = { InAppCallRegistry.hangup() },
        ) { IconCallEnd(tint = it) }
    }
}
