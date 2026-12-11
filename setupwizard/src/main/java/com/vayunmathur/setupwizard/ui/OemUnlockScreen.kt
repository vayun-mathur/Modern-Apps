package com.vayunmathur.setupwizard.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.IconWarning
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SetupAction
import com.vayunmathur.library.ui.SetupScaffold
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.setupwizard.R
import com.vayunmathur.setupwizard.platform.SetupUiState
import com.vayunmathur.setupwizard.ui.components.SetupCheckboxRow

/**
 * The unlocked-bootloader warning in full, reached from the welcome step instead of the next
 * step when the bootloader is unlocked.
 *
 * Continuing is gated twice: a countdown that has to run out, and a box that has to be ticked.
 * That is deliberate friction - locking the bootloader later wipes the device, so this is the
 * last cheap moment to do it, and the screen is designed to be read rather than dismissed.
 */
@Composable
fun OemUnlockScreen(
    state: SetupUiState,
    onStartAckTimer: () -> Unit,
    onRebootToBootloader: () -> Unit,
    onContinue: () -> Unit,
) {
    var acknowledged by rememberSaveable { mutableStateOf(false) }
    val twoPane = isExpandedWidth() || (isMediumWidth() && isCompactHeight())

    LaunchedEffect(Unit) { onStartAckTimer() }

    val secondsLeft = state.bootloaderAckSeconds
    val continueLabel =
        if (secondsLeft == 0) {
            stringResource(R.string.continue_without_locking)
        } else {
            stringResource(R.string.continue_without_locking_timer, secondsLeft)
        }

    SetupScaffold(
        title = stringResource(R.string.lock_your_bootloader),
        subtitle = stringResource(R.string.oem_unlocked_warning),
        icon = {
            IconWarning(
                modifier = Modifier.clearAndSetSemantics {},
                tint = MaterialTheme.colorScheme.error,
            )
        },
        primaryAction =
            SetupAction(
                stringResource(R.string.reboot_to_bootloader),
                onRebootToBootloader,
            ),
        secondaryAction =
            SetupAction(
                label = continueLabel,
                onClick = onContinue,
                enabled = secondsLeft == 0 && acknowledged,
            ),
    ) {
        if (twoPane) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
                verticalAlignment = Alignment.Top,
            ) {
                OemUnlockDetails(modifier = Modifier.weight(1f))
                Card(
                    modifier = Modifier.weight(1f),
                    colors =
                        CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                ) {
                    Column(
                        modifier = Modifier.padding(Spacing.md),
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        OemUnlockConsentSection(
                            acknowledged = acknowledged,
                            onAcknowledgedChange = { acknowledged = it },
                            countdownComplete = secondsLeft == 0,
                        )
                    }
                }
            }
        } else {
            OemUnlockDetails(modifier = Modifier.fillMaxWidth())
            OemUnlockConsentSection(
                acknowledged = acknowledged,
                onAcknowledgedChange = { acknowledged = it },
                countdownComplete = secondsLeft == 0,
            )
        }
    }
}

@Composable
private fun OemUnlockDetails(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Text(
            stringResource(R.string.oem_unlock_fullscreen_desc),
            style = MaterialTheme.typography.bodyMedium,
        )
        Column(
            modifier = Modifier.semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Text(
                stringResource(R.string.visit_this_link_on_another_device),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.oem_lock_url),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun OemUnlockConsentSection(
    acknowledged: Boolean,
    onAcknowledgedChange: (Boolean) -> Unit,
    countdownComplete: Boolean,
) {
    SetupCheckboxRow(
        checked = acknowledged,
        onCheckedChange = onAcknowledgedChange,
        label = stringResource(R.string.oem_unlock_ack_risks),
    )
    if (countdownComplete && !acknowledged) {
        Text(
            text = stringResource(R.string.oem_unlock_countdown_ready),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}
