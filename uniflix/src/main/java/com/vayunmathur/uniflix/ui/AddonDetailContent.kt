package com.vayunmathur.uniflix.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconWarning
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.uniflix.domain.AddonKind
import com.vayunmathur.uniflix.platform.AddonRow
import com.vayunmathur.uniflix.platform.configString
import com.vayunmathur.uniflix.platform.isAddonSignedIn
import com.vayunmathur.uniflix.platform.mergeConfigJson
import com.vayunmathur.uniflix.platform.removeConfigKeys

/**
 * Stateless per-addon detail body: manifest identity, health, toggles and
 * settings JSON for one [AddonRow]. Split out of [AddonDetailScreen] so
 * screenshot captures render it from a literal row.
 *
 * On medium/expanded widths the identity/account column and the settings
 * column sit side by side (the same Row split DetailContent uses for
 * poster + overview), the container widens past the phone measure, and
 * the config editor grows tall enough to edit JSON in place. On compact
 * widths everything stacks in one column as before.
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
    signingIn: Boolean = false,
) {
    val wide = isMediumWidth()
    AppScaffold(
        title = row?.entity?.name ?: "Addon",
        onNavigateBack = onBack,
    ) { padding ->
        DesktopMaxWidthContainer(
            Modifier.padding(padding),
            maxWidth = if (wide) 1080.dp else 720.dp,
        ) {
            if (row == null) {
                Text("Addon not found.", modifier = Modifier.padding(16.dp))
                return@DesktopMaxWidthContainer
            }
            val entity = row.entity
            var configDraft by remember(entity.configJson) { mutableStateOf(entity.configJson) }
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Manifest: ${entity.manifestUrl}", style = MaterialTheme.typography.bodySmall)
                if (entity.version.isNotBlank()) {
                    Text("Version: ${entity.version}")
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
                                modifier = Modifier.semantics {
                                    liveRegion = LiveRegionMode.Polite
                                },
                            )
                        }
                    }
                }
                if (wide) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AddonTogglesAndAccount(
                                row = row,
                                wide = true,
                                signingIn = signingIn,
                                onToggleEnabled = onToggleEnabled,
                                onToggleDefault = onToggleDefault,
                                onTest = onTest,
                                onRefresh = onRefresh,
                                onSignIn = onSignIn,
                                onSignOut = onSignOut,
                                onConfigDraftChange = { configDraft = it },
                                configDraft = configDraft,
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AddonSettingsColumn(
                                row = row,
                                wide = true,
                                configDraft = configDraft,
                                onConfigDraftChange = { configDraft = it },
                                onSaveConfig = onSaveConfig,
                                onRemove = onRemove,
                            )
                        }
                    }
                } else {
                    AddonTogglesAndAccount(
                        row = row,
                        wide = false,
                        signingIn = signingIn,
                        onToggleEnabled = onToggleEnabled,
                        onToggleDefault = onToggleDefault,
                        onTest = onTest,
                        onRefresh = onRefresh,
                        onSignIn = onSignIn,
                        onSignOut = onSignOut,
                        onConfigDraftChange = { configDraft = it },
                        configDraft = configDraft,
                    )
                    AddonSettingsColumn(
                        row = row,
                        wide = false,
                        configDraft = configDraft,
                        onConfigDraftChange = { configDraft = it },
                        onSaveConfig = onSaveConfig,
                        onRemove = onRemove,
                    )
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
    onConfigDraftChange: (String) -> Unit,
    configDraft: String,
) {
    val entity = row.entity
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Enabled")
        Switch(checked = entity.enabled, onCheckedChange = { onToggleEnabled(row) })
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Default addon")
        Switch(
            checked = row.isDefault,
            onCheckedChange = { onToggleDefault(row) },
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { onTest(row) }) { Text("Test") }
        OutlinedButton(onClick = { onRefresh(row) }) { Text("Refresh manifest") }
    }
    if (entity.kind == AddonKind.JS) {
        var username by remember(entity.configJson) {
            mutableStateOf(configString(entity.configJson, "username") ?: "")
        }
        var password by remember(entity.dbId) { mutableStateOf("") }
        val signedIn = isAddonSignedIn(entity.configJson)
        Text("Account", style = MaterialTheme.typography.titleMedium)
        if (signedIn) {
            Text("Signed in — session saved on this device.")
        } else {
            Text("Not signed in.")
        }
        if (wide) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    modifier = Modifier.weight(1f)
                        .semantics { contentType = ContentType.Username },
                    singleLine = true,
                    label = { Text("Username or email") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.weight(1f)
                        .semantics { contentType = ContentType.Password },
                    singleLine = true,
                    label = { Text("Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            }
        } else {
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                modifier = Modifier.fillMaxWidth()
                    .semantics { contentType = ContentType.Username },
                singleLine = true,
                label = { Text("Username or email") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                modifier = Modifier.fillMaxWidth()
                    .semantics { contentType = ContentType.Password },
                singleLine = true,
                label = { Text("Password") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
        }
        Button(
            onClick = { onSignIn(entity.dbId, username, password) },
            enabled = !signingIn && username.isNotBlank() && password.isNotBlank(),
        ) { Text(if (signingIn) "Signing in…" else "Sign in") }
        if (signedIn) {
            OutlinedButton(onClick = { onSignOut(entity.dbId) }) { Text("Sign out") }
            Text(
                "Sign out clears the saved session on this device. " +
                    "Your username and password stay saved, so signing back in needs no re-typing.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            "Your password is stored only in this app's encrypted on-device settings, " +
                "and is used to sign in and refresh the session.",
            style = MaterialTheme.typography.bodySmall,
        )
        if (entity.addonId.contains("netflix", ignoreCase = true)) {
            var viewableId by remember(entity.configJson) {
                mutableStateOf(configString(entity.configJson, "viewableId") ?: "")
            }
            Text("Netflix (experimental)", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = viewableId,
                onValueChange = { newValue ->
                    viewableId = newValue
                    onConfigDraftChange(
                        if (newValue.isBlank()) {
                            removeConfigKeys(configDraft, setOf("viewableId"))
                        } else {
                            mergeConfigJson(
                                configDraft, mapOf("viewableId" to newValue.trim()),
                            )
                        },
                    )
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Netflix title ID (viewableId)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Text(
                "Netflix title ID for the experimental plugin; Netflix titles " +
                    "cannot play in UniFlix yet. The number in the title's " +
                    "netflix.com/title/<id> link. Save it with Save settings. " +
                    "Netflix may also need appKey, appId and appKeyVersion in the JSON.",
                style = MaterialTheme.typography.bodySmall,
            )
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
        if (entity.kind == AddonKind.JS) {
            "Advanced settings (JSON, optional)"
        } else {
            "Addon settings (JSON)"
        },
        style = MaterialTheme.typography.titleMedium,
    )
    if (entity.kind == AddonKind.JS) {
        Text(
            "Session keys are saved automatically when you sign in. Optional keys: " +
                "Netflix appKey / appId / appKeyVersion, Paramount+ deviceType / " +
                "appVersion / licenseUrl, Disney+ region / configUrl, Max profileId.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
    OutlinedTextField(
        value = configDraft,
        onValueChange = onConfigDraftChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Settings JSON") },
        minLines = if (wide) 12 else 3,
        maxLines = if (wide) 20 else 6,
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
    )
    Button(
        onClick = { onSaveConfig(entity.dbId, configDraft) },
        enabled = configDraft != entity.configJson,
    ) { Text("Save settings") }
    OutlinedButton(onClick = { onRemove(row) }) { Text("Remove addon") }
}
