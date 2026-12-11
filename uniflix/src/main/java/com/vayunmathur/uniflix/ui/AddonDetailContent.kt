package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.IconWarning
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.domain.AddonKind
import com.vayunmathur.uniflix.platform.AddonRow
import com.vayunmathur.uniflix.platform.configString
import com.vayunmathur.uniflix.platform.isAddonSignedIn
import com.vayunmathur.uniflix.platform.mergeConfigJson
import com.vayunmathur.uniflix.platform.removeConfigKeys

/**
 * Stateless per-addon detail body: manifest identity, health, toggles and
 * settings JSON for one [AddonRow]. On medium/expanded widths the
 * identity/account column and the settings column sit side by side.
 */
@Composable
fun AddonDetailContent(
    row: AddonRow?,
    onBack: () -> Unit,
    onToggleEnabled: (AddonRow) -> Unit = {},
    onToggleDefault: (AddonRow) -> Unit = {},
    onTest: (AddonRow) -> Unit = {},
    onRefresh: (AddonRow) -> Unit = {},
    onSaveConfig: (Long, String) -> Unit = { _, _ -> },
    onRemove: (AddonRow) -> Unit = {},
    onSignIn: (Long, String, String) -> Unit = { _, _, _ -> },
    onSignOut: (Long) -> Unit = {},
    onCopyDiagnostics: (AddonRow) -> Unit = {},
    signingIn: Boolean = false,
) {
    val wide = isMediumWidth()
    AppScaffold(
        title = row?.entity?.name ?: stringResource(R.string.addon),
        onNavigateBack = onBack,
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding), maxWidth = if (wide) 1080.dp else 720.dp) {
            if (row == null) {
                Text(stringResource(R.string.addon_not_found), modifier = Modifier.padding(16.dp))
                return@DesktopMaxWidthContainer
            }
            val entity = row.entity
            var configDraft by remember(entity.configJson) { mutableStateOf(entity.configJson) }
            val accountSection: @Composable () -> Unit = {
                AddonTogglesAndAccount(
                    row = row, wide = wide, signingIn = signingIn,
                    onToggleEnabled = onToggleEnabled, onToggleDefault = onToggleDefault,
                    onTest = onTest, onRefresh = onRefresh, onSignIn = onSignIn,
                    onSignOut = onSignOut, onCopyDiagnostics = onCopyDiagnostics,
                    onConfigDraftChange = { configDraft = it }, configDraft = configDraft,
                )
            }
            val settingsSection: @Composable () -> Unit = {
                AddonSettingsColumn(
                    row = row, wide = wide, configDraft = configDraft,
                    onConfigDraftChange = { configDraft = it },
                    onSaveConfig = onSaveConfig, onRemove = onRemove,
                )
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.manifest_value, entity.manifestUrl),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (entity.version.isNotBlank()) {
                    Text(
                        stringResource(R.string.version_value, entity.version),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                entity.lastError?.let { error ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconWarning()
                            Text(
                                error,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                }
                if (wide) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            accountSection()
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            settingsSection()
                        }
                    }
                } else {
                    accountSection()
                    settingsSection()
                }
            }
        }
    }
}

@Composable
private fun AddonTogglesAndAccount(
    row: AddonRow,
    wide: Boolean,
    signingIn: Boolean,
    onToggleEnabled: (AddonRow) -> Unit,
    onToggleDefault: (AddonRow) -> Unit,
    onTest: (AddonRow) -> Unit,
    onRefresh: (AddonRow) -> Unit,
    onSignIn: (Long, String, String) -> Unit,
    onSignOut: (Long) -> Unit,
    onCopyDiagnostics: (AddonRow) -> Unit,
    onConfigDraftChange: (String) -> Unit,
    configDraft: String,
) {
    val entity = row.entity
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = entity.enabled,
                role = Role.Switch,
                onValueChange = { onToggleEnabled(row) },
            ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.enabled),
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Switch(checked = entity.enabled, onCheckedChange = null)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = row.isDefault,
                role = Role.Switch,
                onValueChange = { onToggleDefault(row) },
            ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.default_addon),
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Switch(checked = row.isDefault, onCheckedChange = null)
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(onClick = { onTest(row) }) { Text(stringResource(R.string.test)) }
        OutlinedButton(onClick = { onRefresh(row) }) { Text(stringResource(R.string.refresh_manifest)) }
        OutlinedButton(onClick = { onCopyDiagnostics(row) }) {
            IconCopy()
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.copy_diagnostics))
        }
    }
    if (entity.kind == AddonKind.JS) {
        var username by remember(entity.configJson) {
            mutableStateOf(configString(entity.configJson, "username") ?: "")
        }
        var password by remember(entity.dbId) { mutableStateOf("") }
        val signedIn = isAddonSignedIn(entity.configJson)
        val canSignIn = !signingIn && username.isNotBlank() && password.isNotBlank()
        Text(
            stringResource(R.string.account),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(stringResource(if (signedIn) R.string.signed_in else R.string.not_signed_in))
        AddonCredentialFields(
            username = username,
            onUsernameChange = { username = it },
            password = password,
            onPasswordChange = { password = it },
            wide = wide,
            onSubmit = { if (canSignIn) onSignIn(entity.dbId, username.trim(), password) },
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = { onSignIn(entity.dbId, username.trim(), password) },
                enabled = canSignIn,
            ) { Text(stringResource(if (signingIn) R.string.signing_in else R.string.sign_in)) }
            if (signedIn) {
                OutlinedButton(onClick = { onSignOut(entity.dbId) }) {
                    Text(stringResource(R.string.sign_out))
                }
            }
        }
        if (entity.addonId.contains("netflix", ignoreCase = true)) {
            var viewableId by remember(entity.configJson) {
                mutableStateOf(configString(entity.configJson, "viewableId") ?: "")
            }
            Text(
                stringResource(R.string.netflix_experimental),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            OutlinedTextField(
                value = viewableId,
                onValueChange = { newValue ->
                    viewableId = newValue
                    onConfigDraftChange(
                        if (newValue.isBlank()) {
                            removeConfigKeys(configDraft, setOf("viewableId"))
                        } else {
                            mergeConfigJson(configDraft, mapOf("viewableId" to newValue.trim()))
                        },
                    )
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.netflix_title_id)) },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Done,
                ),
            )
            Text(stringResource(R.string.netflix_title_id_hint), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AddonSettingsColumn(
    row: AddonRow,
    wide: Boolean,
    configDraft: String,
    onConfigDraftChange: (String) -> Unit,
    onSaveConfig: (Long, String) -> Unit,
    onRemove: (AddonRow) -> Unit,
) {
    val entity = row.entity
    Text(
        stringResource(
            if (entity.kind == AddonKind.JS) R.string.addon_settings_advanced else R.string.addon_settings,
        ),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
    OutlinedTextField(
        value = configDraft,
        onValueChange = onConfigDraftChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.settings_json)) },
        minLines = if (wide) 12 else 3,
        maxLines = if (wide) 20 else 6,
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
    )
    Button(
        onClick = { onSaveConfig(entity.dbId, configDraft) },
        enabled = configDraft != entity.configJson,
    ) { Text(stringResource(R.string.save_settings)) }
    OutlinedButton(onClick = { onRemove(row) }) { Text(stringResource(R.string.remove_addon)) }
}
