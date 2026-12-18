package com.vayunmathur.remote.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.FilledIconButton
import com.vayunmathur.library.ui.FilledTonalIconButton
import com.vayunmathur.library.ui.IconApps
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconFastForward
import com.vayunmathur.library.ui.IconFastRewind
import com.vayunmathur.library.ui.IconHdmi
import com.vayunmathur.library.ui.IconKeyboard
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconVolumeDown
import com.vayunmathur.library.ui.IconVolumeOff
import com.vayunmathur.library.ui.IconVolumeUp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberHaptics
import com.vayunmathur.remote.R
import com.vayunmathur.remote.domain.RemoteProtocol
import com.vayunmathur.remote.domain.TvKeyCode

/**
 * Minimalist lower remote deck: vertical Volume pill on the left, playback + keyboard/apps
 * in the center, and vertical Channel + HDMI Input pill on the right.
 */
@Composable
fun MediaControlsSection(
    enabled: Boolean,
    keyboardHighlighted: Boolean,
    onKey: (Int, RemoteProtocol.KeyDirection) -> Unit,
    onOpenKeyboard: () -> Unit,
    onOpenApps: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    val volUpA11y = stringResource(R.string.a11y_volume_up)
    val volDownA11y = stringResource(R.string.a11y_volume_down)
    val muteA11y = stringResource(R.string.control_mute)
    val rewindA11y = stringResource(R.string.a11y_rewind)
    val playPauseA11y = stringResource(R.string.a11y_play_pause)
    val ffA11y = stringResource(R.string.a11y_fast_forward)
    val inputA11y = stringResource(R.string.control_input)
    val keyboardA11y = stringResource(R.string.control_keyboard)
    val appsA11y = stringResource(R.string.control_apps)

    fun fire(code: Int) {
        haptics.keyPress()
        onKey(code, RemoteProtocol.KeyDirection.SHORT)
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left vertical Volume pill
        Surface(
            shape = RoundedCornerShape(32.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.width(64.dp),
        ) {
            Column(
                modifier = Modifier.padding(vertical = Spacing.sm),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                IconButton(
                    onClick = { fire(TvKeyCode.VOLUME_UP) },
                    enabled = enabled,
                    modifier = Modifier.size(48.dp).semantics { contentDescription = volUpA11y },
                ) {
                    IconVolumeUp()
                }
                IconButton(
                    onClick = { fire(TvKeyCode.VOLUME_MUTE) },
                    enabled = enabled,
                    modifier = Modifier.size(44.dp).semantics { contentDescription = muteA11y },
                ) {
                    IconVolumeOff()
                }
                IconButton(
                    onClick = { fire(TvKeyCode.VOLUME_DOWN) },
                    enabled = enabled,
                    modifier = Modifier.size(48.dp).semantics { contentDescription = volDownA11y },
                ) {
                    IconVolumeDown()
                }
            }
        }

        // Center playback + keyboard/apps stack
        Column(
            modifier = Modifier.weight(1f).padding(horizontal = Spacing.sm),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = { fire(TvKeyCode.MEDIA_REWIND) },
                    enabled = enabled,
                    modifier = Modifier.size(48.dp).semantics { contentDescription = rewindA11y },
                ) {
                    IconFastRewind()
                }
                FilledTonalIconButton(
                    onClick = { fire(TvKeyCode.MEDIA_PLAY_PAUSE) },
                    enabled = enabled,
                    modifier = Modifier.size(56.dp).semantics { contentDescription = playPauseA11y },
                ) {
                    IconPlay()
                }
                IconButton(
                    onClick = { fire(TvKeyCode.MEDIA_FAST_FORWARD) },
                    enabled = enabled,
                    modifier = Modifier.size(48.dp).semantics { contentDescription = ffA11y },
                ) {
                    IconFastForward()
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (keyboardHighlighted) {
                    FilledIconButton(
                        onClick = onOpenKeyboard,
                        enabled = enabled,
                        modifier = Modifier.size(48.dp).semantics { contentDescription = keyboardA11y },
                    ) {
                        IconKeyboard()
                    }
                } else {
                    FilledTonalIconButton(
                        onClick = onOpenKeyboard,
                        enabled = enabled,
                        modifier = Modifier.size(48.dp).semantics { contentDescription = keyboardA11y },
                    ) {
                        IconKeyboard()
                    }
                }
                FilledTonalIconButton(
                    onClick = onOpenApps,
                    enabled = enabled,
                    modifier = Modifier.size(48.dp).semantics { contentDescription = appsA11y },
                ) {
                    IconApps()
                }
            }
        }

        // Right vertical Channel + HDMI Input pill
        Surface(
            shape = RoundedCornerShape(32.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.width(64.dp),
        ) {
            Column(
                modifier = Modifier.padding(vertical = Spacing.sm),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                IconButton(
                    onClick = { fire(TvKeyCode.CHANNEL_UP) },
                    enabled = enabled,
                    modifier = Modifier.size(48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.control_channel_up),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                IconButton(
                    onClick = { fire(TvKeyCode.TV_INPUT) },
                    enabled = enabled,
                    modifier = Modifier.size(44.dp).semantics { contentDescription = inputA11y },
                ) {
                    IconHdmi()
                }
                IconButton(
                    onClick = { fire(TvKeyCode.CHANNEL_DOWN) },
                    enabled = enabled,
                    modifier = Modifier.size(48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.control_channel_down),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}
