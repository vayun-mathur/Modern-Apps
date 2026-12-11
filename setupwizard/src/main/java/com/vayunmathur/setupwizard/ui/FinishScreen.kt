package com.vayunmathur.setupwizard.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.IconCheckCircle
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SetupAction
import com.vayunmathur.library.ui.SetupScaffold
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.setupwizard.R
import com.vayunmathur.setupwizard.platform.SetupUiState
import com.vayunmathur.setupwizard.ui.components.SetupCheckboxRow

/**
 * The last step, and the only place the wizard writes anything irreversible.
 *
 * The OEM-unlocking checkbox is shown only when there is something to turn off: the bootloader
 * has to be locked, the user has to be the device owner, and the "OEM unlocking" toggle has to
 * currently be on. When it is hidden its value is not read either, so a stale tick from a
 * previous composition cannot leak into [onFinish].
 */
@Composable
fun FinishScreen(
    state: SetupUiState,
    onFinish: (disableOemUnlocking: Boolean) -> Unit,
) {
    var disableOemUnlocking by rememberSaveable { mutableStateOf(state.disableOemUnlockingChecked) }
    val offerOemUnlockingOptOut = state.disableOemUnlockingVisible && state.oemUnlockingEnabled
    val wide = isMediumWidth()

    SetupScaffold(
        title = stringResource(R.string.you_re_all_set_now),
        subtitle =
            stringResource(
                if (state.isPrimaryUser) {
                    R.string.device_setup_done_desc
                } else {
                    R.string.profile_setup_done_desc
                },
            ),
        icon = { IconCheckCircle(modifier = Modifier.clearAndSetSemantics {}) },
        primaryAction =
            SetupAction(
                label = stringResource(R.string.start),
                onClick = { onFinish(offerOemUnlockingOptOut && disableOemUnlocking) },
                enabled = !state.isFinishing,
            ),
    ) {
        if (offerOemUnlockingOptOut) {
            if (wide) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors =
                        CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                ) {
                    SetupCheckboxRow(
                        checked = disableOemUnlocking,
                        onCheckedChange = { disableOemUnlocking = it },
                        label = stringResource(R.string.disable_oem_unlocking),
                        description = stringResource(R.string.disable_oem_unlocking_desc),
                        modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
                    )
                }
            } else {
                SetupCheckboxRow(
                    checked = disableOemUnlocking,
                    onCheckedChange = { disableOemUnlocking = it },
                    label = stringResource(R.string.disable_oem_unlocking),
                    description = stringResource(R.string.disable_oem_unlocking_desc),
                )
            }
        }
    }
}
