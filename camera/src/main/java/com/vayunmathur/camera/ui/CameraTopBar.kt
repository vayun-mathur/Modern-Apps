package com.vayunmathur.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.camera.R
import com.vayunmathur.camera.platform.AspectRatioOption
import com.vayunmathur.camera.platform.FlashMode
import com.vayunmathur.camera.platform.TimerDuration
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconFlashAuto
import com.vayunmathur.library.ui.IconFlashOff
import com.vayunmathur.library.ui.IconFlashOn
import com.vayunmathur.library.ui.IconFlashlight
import com.vayunmathur.library.ui.IconFrontHand
import com.vayunmathur.library.ui.IconGrid
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.IconMicOff
import com.vayunmathur.library.ui.IconTimer
import com.vayunmathur.library.ui.IconToolsLevel
import com.vayunmathur.library.ui.Text

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CameraTopBar(
    flashMode: FlashMode,
    torchEnabled: Boolean,
    hasFlashUnit: Boolean,
    screenFlashAvailable: Boolean = false,
    gridEnabled: Boolean,
    levelEnabled: Boolean,
    aspectRatio: AspectRatioOption,
    stillCropEnabled: Boolean,
    isPhotoType: Boolean,
    isVideoType: Boolean,
    micMuted: Boolean,
    timerDuration: TimerDuration,
    onFlashToggle: () -> Unit,
    onTorchToggle: () -> Unit,
    onGridToggle: () -> Unit,
    onLevelToggle: () -> Unit,
    onAspectCycle: () -> Unit,
    onMicToggle: () -> Unit,
    onTimerCycle: () -> Unit,
    iconRotation: Float,
    palmGestureAvailable: Boolean = false,
    palmGestureEnabled: Boolean = false,
    onPalmGestureToggle: () -> Unit = {},
) {
    val onLabel = stringResource(R.string.a11y_on)
    val offLabel = stringResource(R.string.a11y_off)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            // Centred rather than packed left: the control count changes with the mode (level in photo,
            // mic in video), so a left-aligned row shifts its contents around as you switch modes.
            horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Flash/torch share the same LED: without a flash unit the torch is dead, but a
            // front lens can still flash via the screen (CameraX FLASH_MODE_SCREEN), so the
            // flash cycle stays available there and only the torch long-press goes away.
            // With neither a unit nor screen flash the control is dead, so hide it instead
            // of showing a button that does nothing.
            if (hasFlashUnit || screenFlashAvailable) {
                val flashBg = if (torchEnabled || flashMode != FlashMode.OFF) Color(0xFF3C3C3C) else Color.Transparent
                val flashDesc = when {
                    torchEnabled -> stringResource(R.string.a11y_torch_on)
                    flashMode == FlashMode.ON -> stringResource(R.string.a11y_flash_on)
                    flashMode == FlashMode.AUTO -> stringResource(R.string.a11y_flash_auto)
                    else -> stringResource(R.string.a11y_flash_off)
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .semantics {
                            contentDescription = flashDesc
                            role = Role.Button
                        }
                        .combinedClickable(
                            onClick = onFlashToggle,
                            onLongClick = if (hasFlashUnit) onTorchToggle else null,
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(flashBg, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        val flashIconModifier = Modifier.size(22.dp).rotate(iconRotation)
                        if (torchEnabled) {
                            IconFlashlight(flashIconModifier, Color.White)
                        } else {
                            when (flashMode) {
                                FlashMode.ON -> IconFlashOn(flashIconModifier, Color.White)
                                FlashMode.OFF -> IconFlashOff(flashIconModifier, Color.White)
                                FlashMode.AUTO -> IconFlashAuto(flashIconModifier, Color.White)
                            }
                        }
                    }
                }
            }

            val gridBg = if (gridEnabled) Color(0xFF3C3C3C) else Color.Transparent
            val gridLabel = stringResource(R.string.a11y_grid)
            IconButton(
                onClick = onGridToggle,
                modifier = Modifier
                    .size(48.dp)
                    .semantics {
                        contentDescription = gridLabel
                        stateDescription = if (gridEnabled) onLabel else offLabel
                    }
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(gridBg, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    IconGrid(Modifier.size(22.dp).rotate(iconRotation), Color.White)
                }
            }

            // The still crop only binds on the photo sessions (PHOTO/PORTRAIT ImageCapture):
            // hide the picker elsewhere so it can't promise a 1:1 video or pano it won't deliver.
            if (stillCropEnabled) {
                val aspectLabel = stringResource(R.string.settings_aspect_ratio)
                IconButton(
                    onClick = onAspectCycle,
                    modifier = Modifier
                        .height(48.dp)
                        .widthIn(min = 48.dp)
                        .semantics { stateDescription = aspectRatio.label }
                ) {
                    Text(
                        aspectRatio.label,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .rotate(iconRotation)
                            .semantics { contentDescription = aspectLabel },
                    )
                }
            }

            if (isPhotoType) {
                val levelBg = if (levelEnabled) Color(0xFF3C3C3C) else Color.Transparent
                val levelLabel = stringResource(R.string.a11y_level)
                IconButton(
                    onClick = onLevelToggle,
                    modifier = Modifier
                        .size(48.dp)
                        .semantics {
                            contentDescription = levelLabel
                            stateDescription = if (levelEnabled) onLabel else offLabel
                        }
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(levelBg, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconToolsLevel(
                            Modifier.size(22.dp).rotate(iconRotation),
                            Color.White
                        )
                    }
                }
            }

            val timerBg = if (timerDuration != TimerDuration.NONE) Color(0xFF3C3C3C) else Color.Transparent
            val timerTitle = stringResource(R.string.a11y_timer)
            val timerState = if (timerDuration == TimerDuration.NONE) {
                stringResource(R.string.a11y_timer_off)
            } else {
                pluralStringResource(R.plurals.motion_duration, timerDuration.seconds, timerDuration.seconds)
            }
            IconButton(
                onClick = onTimerCycle,
                modifier = Modifier
                    .size(48.dp)
                    .semantics {
                        contentDescription = timerTitle
                        stateDescription = timerState
                    }
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(timerBg, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (timerDuration == TimerDuration.NONE) {
                        IconTimer(Modifier.size(22.dp).rotate(iconRotation), Color.White)
                    } else {
                        val timerLabel = when (timerDuration) {
                            TimerDuration.NONE -> ""
                            TimerDuration.ONE -> "1"
                            TimerDuration.THREE -> "3"
                            TimerDuration.FIVE -> "5"
                            TimerDuration.TEN -> "10"
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconTimer(Modifier.size(14.dp).rotate(iconRotation), Color.White)
                            Text(
                                timerLabel,
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 10.sp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            if (palmGestureAvailable) {
                val palmBg = if (palmGestureEnabled) Color(0xFF3C3C3C) else Color.Transparent
                val palmLabel = stringResource(R.string.a11y_palm_gesture)
                IconButton(
                    onClick = onPalmGestureToggle,
                    modifier =
                        Modifier
                            .size(48.dp)
                            .semantics {
                                contentDescription = palmLabel
                                stateDescription = if (palmGestureEnabled) onLabel else offLabel
                            },
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(40.dp)
                                .background(palmBg, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconFrontHand(Modifier.size(22.dp).rotate(iconRotation), Color.White)
                    }
                }
            }

            if (isVideoType) {
                val micBg = if (micMuted) Color(0xFF3C3C3C) else Color.Transparent
                val micDesc = if (micMuted) {
                    stringResource(R.string.a11y_mic_muted)
                } else {
                    stringResource(R.string.a11y_mic_on)
                }
                IconButton(
                    onClick = onMicToggle,
                    modifier = Modifier
                        .size(48.dp)
                        .semantics { contentDescription = micDesc }
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(micBg, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (micMuted) IconMicOff(Modifier.size(22.dp).rotate(iconRotation), Color.White)
                        else IconMic(Modifier.size(22.dp).rotate(iconRotation), Color.White)
                    }
                }
            }
        }
    }
}
