package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.home.R
import com.vayunmathur.home.domain.CommissioningState
import com.vayunmathur.home.platform.SharingCode
import com.vayunmathur.library.ui.ButtonDefaults
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.LabeledTextField
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text

/** Rename, multi-admin sharing, and removal controls for one Matter device. */
@Composable
fun DeviceManagementSection(
    nodeId: Long,
    currentName: String,
    matterState: CommissioningState,
    sharingCode: SharingCode?,
    onRename: (Long, String) -> Unit,
    onOpenSharingWindow: (Long) -> Unit,
    onRemove: (Long) -> Unit,
) {
    var editName by rememberSaveable(nodeId, currentName) { mutableStateOf(currentName) }
    val canSaveName = editName.isNotBlank() && editName.trim() != currentName
    val saveName = {
        if (canSaveName) onRename(nodeId, editName.trim())
    }
    LabeledTextField(
        value = editName,
        onValueChange = { editName = it },
        label = stringResource(R.string.device_rename_label),
        singleLine = true,
        imeAction = ImeAction.Done,
        keyboardActions = KeyboardActions(onDone = { saveName() }),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(
        onClick = saveName,
        enabled = canSaveName,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.device_rename_save)) }

    if (matterState == CommissioningState.OPERATIONAL) {
        OutlinedButton(
            onClick = { onOpenSharingWindow(nodeId) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.device_share)) }
    }
    if (sharingCode != null) {
        Card(
            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.device_share_manual, sharingCode.manualCode),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (sharingCode.qrCode.isNotBlank()) {
                    Text(
                        sharingCode.qrCode,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
    OutlinedButton(
        onClick = { onRemove(nodeId) },
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        modifier = Modifier.fillMaxWidth(),
    ) {
        IconDelete(modifier = Modifier.clearAndSetSemantics {})
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.device_remove))
    }
}
