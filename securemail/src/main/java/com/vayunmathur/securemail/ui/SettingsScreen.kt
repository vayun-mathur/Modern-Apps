package com.vayunmathur.securemail.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.securemail.R
import com.vayunmathur.securemail.data.MailIdentity
import com.vayunmathur.securemail.platform.MailUiState

/** Settings tab: own addresses (primary + aliases), relay status, public-key export, forget. */
@Composable
fun SettingsScreen(
    state: MailUiState,
    identities: List<MailIdentity>,
    onCreateAlias: (label: String) -> Unit,
    onSetAliasDisabled: (address: String, disabled: Boolean) -> Unit,
    onExportPublicKey: () -> Unit,
    onForget: () -> Unit,
    onDismissMessages: () -> Unit = {},
) {
    val messenger = rememberMessenger()
    val context = LocalContext.current
    val copyPublicKeyDesc = stringResource(R.string.a11y_copy_public_key)
    ConsumeMessage(state.message, messenger, onDismissMessages)
    var newLabel by rememberSaveable { mutableStateOf("") }
    AppScaffold(title = stringResource(R.string.settings)) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                state.error?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            stringResource(R.string.settings_addresses),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() },
                        )
                        identities.forEach { identity ->
                            AddressRow(
                                identity = identity,
                                onCopy = { ExternalIntents.copyToClipboard(context, identity.address, "address") },
                                onSetDisabled = { onSetAliasDisabled(identity.address, it) },
                            )
                        }
                        val canCreateAlias = !state.busy && state.socketConnected
                        fun submitAlias() {
                            if (!canCreateAlias) return
                            onCreateAlias(newLabel.trim())
                            newLabel = ""
                        }
                        OutlinedTextField(
                            value = newLabel,
                            onValueChange = { newLabel = it },
                            label = { Text(stringResource(R.string.settings_alias_label)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { submitAlias() }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = ::submitAlias,
                            enabled = canCreateAlias,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                when {
                                    state.busy -> stringResource(R.string.settings_creating)
                                    !state.socketConnected -> stringResource(R.string.settings_relay_offline)
                                    else -> stringResource(R.string.settings_new_random_alias)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            stringResource(
                                R.string.settings_relay_format,
                                if (state.socketConnected) {
                                    stringResource(R.string.settings_relay_connected)
                                } else {
                                    stringResource(R.string.settings_relay_offline_word)
                                },
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Button(onClick = onExportPublicKey, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.settings_show_public_key),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                state.exportArmor?.let { armor ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, top = 8.dp, end = 4.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                armor.take(600) + if (armor.length > 600) "…" else "",
                                modifier = Modifier.weight(1f).padding(top = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                            )
                            IconButton(
                                onClick = { ExternalIntents.copyToClipboard(context, armor, "public key") },
                                modifier = Modifier.semantics { contentDescription = copyPublicKeyDesc },
                            ) { IconCopy(modifier = Modifier.clearAndSetSemantics {}) }
                        }
                    }
                }
                Button(onClick = onForget, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.settings_forget_identity),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun AddressRow(
    identity: MailIdentity,
    onCopy: () -> Unit,
    onSetDisabled: (Boolean) -> Unit,
) {
    val copyDesc = stringResource(R.string.a11y_copy_address, identity.address)
    val aliasSwitchDesc = stringResource(R.string.a11y_enable_alias, identity.address)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            val title = when {
                identity.isPrimary -> stringResource(R.string.identity_primary)
                identity.label.isNotBlank() -> identity.label
                else -> stringResource(R.string.settings_alias)
            }
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                identity.address,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.settings_key_format, identity.fingerprintHex.take(16)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (identity.disabled) {
                    Text(
                        " ${stringResource(R.string.settings_disabled_suffix).trimStart()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        IconButton(
            onClick = onCopy,
            modifier = Modifier.semantics { contentDescription = copyDesc },
        ) { IconCopy(modifier = Modifier.clearAndSetSemantics {}) }
        if (!identity.isPrimary) {
            Switch(
                checked = !identity.disabled,
                onCheckedChange = { onSetDisabled(!it) },
                modifier = Modifier.semantics { contentDescription = aliasSwitchDesc },
            )
        }
    }
}
