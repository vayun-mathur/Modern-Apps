package com.vayunmathur.everysync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.everysync.R
import com.vayunmathur.everysync.platform.AccountDetailActions
import com.vayunmathur.everysync.platform.VaultUiState
import com.vayunmathur.everysync.platform.dataTypeLabelRes
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DetailSection
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.ShareVaultDialog
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.VaultJoinRequest
import com.vayunmathur.library.ui.VaultMember
import com.vayunmathur.library.ui.rememberMessenger

/**
 * The personal-vaults block on the account detail screen: create-vault plus
 * one row per vault with share (dialog), members and pending requests.
 *
 * Vault creation and sharing live ONLY in EverySync — contacts, calendar,
 * passwords and notes apps get no share buttons or dialogs of their own.
 */
@Composable
fun VaultSharingSection(
    vaults: List<VaultUiState>,
    deviceId: String,
    safetyCode: String?,
    computingCode: Boolean,
    actions: AccountDetailActions,
    modifier: Modifier = Modifier,
) {
    // Non-secret draft title and currently open vault id survive rotation and process death.
    var newTitle by rememberSaveable { mutableStateOf("") }
    var sharing by rememberSaveable { mutableStateOf<String?>(null) }

    DetailSection(
        title = stringResource(R.string.vaults_title),
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = newTitle,
            onValueChange = { newTitle = it },
            label = { Text(stringResource(R.string.vault_new_title)) },
            singleLine = true,
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            OutlinedButton(
                onClick = {
                    actions.createVault("contacts", newTitle.trim())
                    newTitle = ""
                },
                enabled = newTitle.isNotBlank(),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                Text(
                    stringResource(R.string.vault_create_contacts),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(
                onClick = {
                    actions.createVault("calendar", newTitle.trim())
                    newTitle = ""
                },
                enabled = newTitle.isNotBlank(),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                Text(
                    stringResource(R.string.vault_create_calendar),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        vaults.forEach { vault ->
            VaultRow(
                vault = vault,
                onShare = { sharing = vault.meta.vaultId },
                onRefresh = { actions.refreshVaults() },
            )
        }
        if (vaults.isEmpty()) {
            Text(
                stringResource(R.string.vaults_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    val sharingVault = sharing?.let { id -> vaults.firstOrNull { it.meta.vaultId == id } }
    if (sharingVault != null) {
        VaultShareDialog(
            vault = sharingVault,
            deviceId = deviceId,
            safetyCode = safetyCode,
            computingCode = computingCode,
            actions = actions,
            onDismiss = {
                sharing = null
                actions.clearSafetyCode()
            },
        )
    }
}

/** Binds one [VaultUiState] to the shared [ShareVaultDialog]. */
@Composable
private fun VaultShareDialog(
    vault: VaultUiState,
    deviceId: String,
    safetyCode: String?,
    computingCode: Boolean,
    actions: AccountDetailActions,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val shareLinkChooser = stringResource(R.string.share_link_chooser)
    val inviteSent = stringResource(R.string.invite_sent)
    val inviteFailed = stringResource(R.string.invite_failed)
    ShareVaultDialog(
        vaultTitle = vault.meta.title,
        shareLink = vault.shareLink,
        deviceId = deviceId,
        roles = actions.offerableRoles(vault.meta.dataType),
        members = vault.members.map { VaultMember(it.id, it.name, it.role) },
        pendingRequests = vault.requests.map { VaultJoinRequest(it.requesterId, it.name) },
        isOwner = vault.meta.isOwner,
        safetyCode = safetyCode,
        computingCode = computingCode,
        onShareLink = {
            ExternalIntents.shareText(context, vault.shareLink, shareLinkChooser)
        },
        onSendInvite = { recipientId, role ->
            actions.sendInvite(vault.meta.vaultId, recipientId, role) { ok ->
                messenger.show(if (ok) inviteSent else inviteFailed)
            }
        },
        onApproveRequest = { requesterId -> actions.approveRequest(vault.meta.vaultId, requesterId) },
        onDenyRequest = { requesterId -> actions.denyRequest(vault.meta.vaultId, requesterId) },
        onComputeSafetyCode = { recipientId -> actions.computeSafetyCode(recipientId) },
        onDismiss = onDismiss,
    )
}

@Composable
private fun VaultRow(
    vault: VaultUiState,
    onShare: () -> Unit,
    onRefresh: () -> Unit,
) {
    val typeLabel =
        dataTypeLabelRes(vault.meta.dataType)?.let { stringResource(it) }
            ?: vault.meta.dataType
    val refreshDesc = stringResource(R.string.vault_refresh_description, vault.meta.title)
    val shareDesc = stringResource(R.string.vault_share_description, vault.meta.title)
    Card(Modifier.fillMaxWidth()) {
        ListItem(
            content = {
                Column {
                    Text(
                        vault.meta.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        typeLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.semantics { contentDescription = refreshDesc },
                    ) {
                        Box(Modifier.clearAndSetSemantics {}) {
                            IconRefresh()
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    Button(
                        onClick = onShare,
                        modifier =
                            Modifier
                                .heightIn(min = 48.dp)
                                .semantics { onClick(label = shareDesc, action = null) },
                    ) {
                        Box(Modifier.clearAndSetSemantics {}) {
                            IconShare()
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(
                            stringResource(R.string.vault_share),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
        )
    }
}
