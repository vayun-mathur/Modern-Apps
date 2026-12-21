package com.vayunmathur.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.camera.R
import com.vayunmathur.camera.platform.CameraMode
import com.vayunmathur.library.ui.IconCamera
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.IconVideoCamera
import com.vayunmathur.library.ui.Text

@Composable
internal fun ModeSelector(
    cameraMode: CameraMode,
    isPhotoType: Boolean,
    sloMoSupported: Boolean?,
    captureForResult: Boolean,
    onModeSelected: (CameraMode) -> Unit,
    videoCaptureForResult: Boolean = false,
) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // IMAGE_CAPTURE callers wait on a still: lock out video/slo-mo/pano/sphere so the
            // user can't wander into a mode whose shutter never resolves the caller's intent.
            val modes =
                if (isPhotoType) {
                    val photoModes =
                        listOf(
                            CameraMode.PORTRAIT to stringResource(R.string.mode_portrait),
                            CameraMode.PHOTO to stringResource(R.string.mode_photo),
                        )
                    if (captureForResult) {
                        photoModes
                    } else {
                        photoModes +
                            listOf(
                                CameraMode.PANORAMA to stringResource(R.string.mode_panorama),
                                CameraMode.PHOTOSPHERE to stringResource(R.string.mode_photosphere),
                            )
                    }
                } else {
                    // Only include Slo-Mo when the back camera supports HFR and not in VIDEO_CAPTURE
                    // intent mode (where every selectable mode must resolve the caller's intent).
                    buildList {
                        if (!videoCaptureForResult && sloMoSupported != false) {
                            add(CameraMode.SLOW_MO to stringResource(R.string.mode_slo_mo))
                        }
                        add(CameraMode.VIDEO to stringResource(R.string.mode_video))
                        add(CameraMode.CINEMATIC to stringResource(R.string.mode_cinematic))
                        add(CameraMode.TIMELAPSE to stringResource(R.string.mode_timelapse))
                    }
                }
            modes.forEach { (mode, label) ->
                val isSelected = cameraMode == mode
                Box(
                    modifier =
                        Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .selectable(
                                selected = isSelected,
                                role = Role.Tab,
                                onClick = { if (!isSelected) onModeSelected(mode) },
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1,
                        softWrap = false,
                        modifier =
                            Modifier
                                .selectedPill(isSelected, RoundedCornerShape(20.dp))
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun BottomBar(
    isPhotoType: Boolean,
    iconRotation: Float,
    onPickerChanged: (Boolean) -> Unit,
    onSettingsClick: () -> Unit,
    photoPickerEnabled: Boolean = true,
    videoPickerEnabled: Boolean = true,
    settingsEnabled: Boolean = true,
) {
    val photoModesDesc = stringResource(R.string.a11y_photo_modes)
    val videoModesDesc = stringResource(R.string.a11y_video_modes)
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier =
                Modifier
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (settingsEnabled) {
                Box(
                    modifier =
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onSettingsClick),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(44.dp)
                                .background(Color(0xFF3C3C3C), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconSettings(
                            tint = Color.White,
                            modifier = Modifier.size(22.dp).rotate(iconRotation),
                        )
                    }
                }
            } else {
                Spacer(Modifier.size(48.dp))
            }

            Row(
                modifier =
                    Modifier
                        .background(Color(0xFF3C3C3C), RoundedCornerShape(24.dp))
                        .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .semantics { contentDescription = photoModesDesc }
                            .selectable(
                                selected = isPhotoType,
                                enabled = photoPickerEnabled,
                                role = Role.Tab,
                                onClick = { if (!isPhotoType) onPickerChanged(true) },
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(36.dp)
                                .selectedPill(isPhotoType, CircleShape, Color(0xFF5C5C5C)),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconCamera(
                            Modifier.size(20.dp).rotate(iconRotation),
                            if (photoPickerEnabled) Color.White else Color(0xFF777777),
                        )
                    }
                }
                Box(
                    modifier =
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .semantics { contentDescription = videoModesDesc }
                            // IMAGE_CAPTURE callers wait on a still: the video picker stays disabled so
                            // the user can't enter a mode whose shutter never resolves the intent.
                            .selectable(
                                selected = !isPhotoType,
                                enabled = videoPickerEnabled,
                                role = Role.Tab,
                                onClick = { if (isPhotoType) onPickerChanged(false) },
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(36.dp)
                                .selectedPill(!isPhotoType, CircleShape, Color(0xFF5C5C5C)),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconVideoCamera(
                            Modifier.size(20.dp).rotate(iconRotation),
                            if (videoPickerEnabled) Color.White else Color(0xFF777777),
                        )
                    }
                }
            }

            Spacer(Modifier.size(48.dp))
        }
    }
}
