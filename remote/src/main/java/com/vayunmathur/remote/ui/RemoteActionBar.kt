package com.vayunmathur.remote.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClosedCaption
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberHaptics
import com.vayunmathur.remote.R
import com.vayunmathur.remote.domain.RemoteProtocol
import com.vayunmathur.remote.domain.TvKeyCode

/** Quiet bottom strip for Captions, TV Settings, and hardware phone volume-key toggle. */
@Composable
fun RemoteActionBar(
    enabled: Boolean,
    hardwareVolumeKeys: Boolean,
    onSendKey: (Int, RemoteProtocol.KeyDirection) -> Unit,
    onToggleHardwareVolume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    val captionsA11y = stringResource(R.string.control_captions)
    val settingsA11y = stringResource(R.string.control_settings)

    fun fire(code: Int) {
        haptics.keyPress()
        onSendKey(code, RemoteProtocol.KeyDirection.SHORT)
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { fire(TvKeyCode.CAPTIONS) },
                enabled = enabled,
                modifier = Modifier.semantics { contentDescription = captionsA11y },
            ) {
                IconClosedCaption(tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(
                onClick = { fire(TvKeyCode.SETTINGS) },
                enabled = enabled,
                modifier = Modifier.semantics { contentDescription = settingsA11y },
            ) {
                IconSettings(tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        FilterChip(
            selected = hardwareVolumeKeys,
            onClick = onToggleHardwareVolume,
            label = {
                Text(
                    if (hardwareVolumeKeys) {
                        stringResource(R.string.control_hw_volume_on)
                    } else {
                        stringResource(R.string.control_hw_volume_off)
                    },
                )
            },
        )
    }
}
