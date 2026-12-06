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
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.uniflix.domain.AddonKind
import com.vayunmathur.uniflix.platform.AddonRow
import com.vayunmathur.uniflix.platform.configString
import com.vayunmathur.uniflix.platform.isAddonSignedIn
import com.vayunmathur.uniflix.platform.mergeConfigJson
import com.vayunmathur.uniflix.platform.removeConfigKeys
import androidx.compose.ui.text.input.PasswordVisualTransformation

/**
 * Stateless per-addon detail body: manifest identity, health, toggles and
 * settings JSON for one [AddonRow]. Split out of [AddonDetailScreen] so
 * screenshot captures render it from a literal row.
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
    AppScaffold(
        title = row?.entity?.name ?: "Addon",
        onNavigateBack = onBack,
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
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
                entity.lastError?.let { Text("Last error: $it") }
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
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Username or email") },
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Password") },
                        visualTransformation = PasswordVisualTransformation(),
                    )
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
                                configDraft = if (newValue.isBlank()) {
                                    removeConfigKeys(configDraft, setOf("viewableId"))
                                } else {
                                    mergeConfigJson(
                                        configDraft, mapOf("viewableId" to newValue.trim()),
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Netflix title ID (viewableId)") },
                        )
                        Text(
                            "Netflix title ID for the experimental plugin; Netflix titles " +
                                "cannot play in UniFlix yet. The number in the title's " +
                                "netflix.com/title/<id> link. Save it with Save settings below. " +
                                "Netflix may also need appKey, appId and appKeyVersion in the JSON below.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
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
                    onValueChange = { configDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                )
                Button(
                    onClick = { onSaveConfig(entity.dbId, configDraft) },
                    enabled = configDraft != entity.configJson,
                ) { Text("Save settings") }
                OutlinedButton(onClick = { onRemove(row) }) { Text("Remove addon") }
            }
        }
    }
}
