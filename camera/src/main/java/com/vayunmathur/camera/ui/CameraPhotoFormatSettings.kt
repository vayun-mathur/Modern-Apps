package com.vayunmathur.camera.ui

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
import com.vayunmathur.camera.platform.AvifCodecProbe
import com.vayunmathur.camera.platform.PhotoFormat
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.SelectableDropdownMenuItem
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.Text

/**
 * Photo-format picker owned by [SettingsPage]: JPEG vs AVIF stills,
 * following the dropdown pattern of [CameraCodecSettings]. Gates AVIF on
 * [AvifCodecProbe.isAvifEncodingAvailable] so devices without an OS AVIF/AV1
 * encoder only show JPEG and cannot select AVIF.
 */
@Composable
fun CameraPhotoFormatSettings(
    photoFormat: PhotoFormat,
    onPhotoFormatChange: (PhotoFormat) -> Unit,
    modifier: Modifier = Modifier,
    avifAvailable: Boolean = remember { AvifCodecProbe.isAvifEncodingAvailable() },
) {
    val availableFormats = remember(avifAvailable) {
        buildList {
            add(PhotoFormat.JPEG)
            if (avifAvailable) add(PhotoFormat.AVIF)
        }
    }
    val effectiveFormat = if (avifAvailable) photoFormat else PhotoFormat.JPEG

    SettingsSection(title = stringResource(R.string.settings_photo_format), modifier = modifier) {
        var expanded by rememberSaveable { mutableStateOf(false) }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            OutlinedButton(
                onClick = { expanded = true },
                enabled = availableFormats.size > 1,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "${stringResource(effectiveFormat.labelRes)} — ${stringResource(effectiveFormat.descriptionRes)}",
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Start,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (availableFormats.size > 1) {
                    IconArrowDropDown()
                }
            }
            DropdownMenu(
                expanded = expanded && availableFormats.size > 1,
                onDismissRequest = { expanded = false },
            ) {
                availableFormats.forEach { format ->
                    SelectableDropdownMenuItem(
                        selected = format == effectiveFormat,
                        onClick = {
                            onPhotoFormatChange(format)
                            expanded = false
                        },
                        text = {
                            Column {
                                Text(
                                    stringResource(format.labelRes),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    stringResource(format.descriptionRes),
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
