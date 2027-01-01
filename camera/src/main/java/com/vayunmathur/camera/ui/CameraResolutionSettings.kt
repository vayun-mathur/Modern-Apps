package com.vayunmathur.camera.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.camera.R
import com.vayunmathur.camera.domain.PhotoResolutionOption
import com.vayunmathur.camera.domain.PhotoResolutionTier
import com.vayunmathur.camera.domain.ResolutionPolicy
import com.vayunmathur.camera.domain.VideoResolutionTier
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.SelectableDropdownMenuItem
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.Text

/**
 * Photo-resolution and video-resolution pickers owned by [SettingsPage].
 *
 * Photo resolution displays dynamically resolved MP labels (e.g. `Full (12 MP)`, `Medium (8 MP)`,
 * `Small (3.1 MP)`) and omits duplicate tiers on low-MP sensors. Video resolution hides `4K · 2160p`
 * when no camera lens on the device supports UHD `3840×2160`.
 */
@Composable
fun CameraResolutionSettings(
    photoResolution: PhotoResolutionTier,
    photoResolutionOptions: List<PhotoResolutionOption>,
    videoResolution: VideoResolutionTier,
    supportsUhd4k: Boolean,
    onPhotoResolutionChange: (PhotoResolutionTier) -> Unit,
    onVideoResolutionChange: (VideoResolutionTier) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        PhotoResolutionDropdown(
            photoResolution = photoResolution,
            options = photoResolutionOptions,
            onPhotoResolutionChange = onPhotoResolutionChange,
        )
        VideoResolutionDropdown(
            videoResolution = videoResolution,
            supportsUhd4k = supportsUhd4k,
            onVideoResolutionChange = onVideoResolutionChange,
        )
    }
}

@Composable
private fun PhotoResolutionDropdown(
    photoResolution: PhotoResolutionTier,
    options: List<PhotoResolutionOption>,
    onPhotoResolutionChange: (PhotoResolutionTier) -> Unit,
) {
    val safeOptions =
        remember(options) {
            options.ifEmpty {
                PhotoResolutionTier.entries.map { PhotoResolutionOption(it, null, null) }
            }
        }
    val selectedOption =
        safeOptions.firstOrNull { it.tier == photoResolution }
            ?: safeOptions.first()
    SettingsSection(title = stringResource(R.string.settings_photo_resolution)) {
        var expanded by rememberSaveable { mutableStateOf(false) }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
        ) {
            OutlinedButton(
                onClick = { expanded = true },
                enabled = safeOptions.size > 1,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    photoResolutionOptionLabel(selectedOption),
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Start,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (safeOptions.size > 1) {
                    IconArrowDropDown()
                }
            }
            DropdownMenu(
                expanded = expanded && safeOptions.size > 1,
                onDismissRequest = { expanded = false },
            ) {
                safeOptions.forEach { option ->
                    SelectableDropdownMenuItem(
                        selected = option.tier == selectedOption.tier,
                        onClick = {
                            onPhotoResolutionChange(option.tier)
                            expanded = false
                        },
                        text = {
                            Text(
                                photoResolutionOptionLabel(option),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        selectedLeadingIcon = { IconCheck() },
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoResolutionDropdown(
    videoResolution: VideoResolutionTier,
    supportsUhd4k: Boolean,
    onVideoResolutionChange: (VideoResolutionTier) -> Unit,
) {
    val availableTiers = remember(supportsUhd4k) { ResolutionPolicy.availableVideoTiers(supportsUhd4k) }
    val effectiveTier =
        ResolutionPolicy.selectVideoQuality(availableTiers.toSet(), videoResolution)
    SettingsSection(title = stringResource(R.string.settings_video_resolution)) {
        var expanded by rememberSaveable { mutableStateOf(false) }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
        ) {
            OutlinedButton(
                onClick = { expanded = true },
                enabled = availableTiers.size > 1,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "${stringResource(videoResolutionLabelRes(effectiveTier))} · " +
                        stringResource(videoResolutionDescriptionRes(effectiveTier)),
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Start,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (availableTiers.size > 1) {
                    IconArrowDropDown()
                }
            }
            DropdownMenu(
                expanded = expanded && availableTiers.size > 1,
                onDismissRequest = { expanded = false },
            ) {
                availableTiers.forEach { tier ->
                    SelectableDropdownMenuItem(
                        selected = tier == effectiveTier,
                        onClick = {
                            onVideoResolutionChange(tier)
                            expanded = false
                        },
                        text = {
                            Column {
                                Text(
                                    stringResource(videoResolutionLabelRes(tier)),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    stringResource(videoResolutionDescriptionRes(tier)),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        selectedLeadingIcon = { IconCheck() },
                    )
                }
            }
        }
    }
}

@Composable
internal fun photoResolutionOptionLabel(option: PhotoResolutionOption): String {
    val tierLabel = stringResource(photoResolutionTierLabelRes(option.tier))
    val mp = option.megapixelsLabel
    return if (mp != null) {
        stringResource(R.string.photo_resolution_option_with_mp, tierLabel, mp)
    } else {
        tierLabel
    }
}

@StringRes
internal fun photoResolutionTierLabelRes(tier: PhotoResolutionTier): Int =
    when (tier) {
        PhotoResolutionTier.FULL -> R.string.photo_resolution_full
        PhotoResolutionTier.MEDIUM -> R.string.photo_resolution_medium
        PhotoResolutionTier.SMALL -> R.string.photo_resolution_small
    }

@StringRes
internal fun videoResolutionLabelRes(tier: VideoResolutionTier): Int =
    when (tier) {
        VideoResolutionTier.UHD_4K -> R.string.video_resolution_uhd_label
        VideoResolutionTier.FHD_1080P -> R.string.video_resolution_fhd_label
        VideoResolutionTier.HD_720P -> R.string.video_resolution_hd_label
    }

@StringRes
internal fun videoResolutionDescriptionRes(tier: VideoResolutionTier): Int =
    when (tier) {
        VideoResolutionTier.UHD_4K -> R.string.video_resolution_uhd_description
        VideoResolutionTier.FHD_1080P -> R.string.video_resolution_fhd_description
        VideoResolutionTier.HD_720P -> R.string.video_resolution_hd_description
    }
