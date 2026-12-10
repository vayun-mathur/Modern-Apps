package com.vayunmathur.uniflix.ui.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvListRow
import com.vayunmathur.library.tv.TvScreenHeader
import com.vayunmathur.library.tv.TvSwitchRow
import com.vayunmathur.library.tv.TvTextField
import com.vayunmathur.library.tv.tvContentStart
import com.vayunmathur.library.ui.IconArrowDownward
import com.vayunmathur.library.ui.IconArrowUpward
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.library.ui.IconUpload
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.domain.AddonKind
import com.vayunmathur.uniflix.platform.AddonRow
import com.vayunmathur.uniflix.platform.configString
import com.vayunmathur.uniflix.platform.isAddonSignedIn
import com.vayunmathur.uniflix.platform.mergeConfigJson
import com.vayunmathur.uniflix.platform.removeConfigKeys

/**
 * Stateless TV per-addon detail body: manifest identity, health,
 * enable/default toggles, account sign-in/sign-out, the opaque settings JSON
 * and remove — same ops as the phone detail, in a column constrained to
 * ~900dp so rows stay readable. Split out of [TvAddonDetailPage] so
 * screenshot captures render it from a literal row.
 */
@Composable
fun TvAddonDetailContent(
    row: AddonRow,
    signingIn: Boolean,
    onToggleEnabled: (AddonRow) -> Unit,
    onToggleDefault: (AddonRow) -> Unit,
    onTest: (AddonRow) -> Unit,
    onRefresh: (AddonRow) -> Unit,
    onRemove: (AddonRow) -> Unit,
    onSignIn: (Long, String, String) -> Unit,
    onSignOut: (Long) -> Unit,
    onImportJs: () -> Unit,
    onSaveConfig: (Long, String) -> Unit,
    onCopyDiagnostics: (AddonRow) -> Unit = {},
    onMoveUp: (AddonRow) -> Unit = {},
    onMoveDown: (AddonRow) -> Unit = {},
    canMoveUp: Boolean = false,
    canMoveDown: Boolean = false,
    refreshing: Boolean = false,
    testing: Boolean = false,
    initialPassword: String = "",
    firstFocusRequester: FocusRequester? = null,
) {
    val entity = row.entity
    var configDraft by remember(entity.configJson) { mutableStateOf(entity.configJson) }

    Column(Modifier.fillMaxSize()) {
        TvScreenHeader(title = entity.name)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = tvContentStart(), end = 48.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                Modifier.widthIn(max = 900.dp).align(Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TvListRow(
                        headline = stringResource(R.string.manifest_label),
                        onClick = {}, enabled = false,
                        supporting = entity.manifestUrl,
                    )
                    if (entity.version.isNotBlank()) {
                        TvListRow(
                            headline = stringResource(R.string.version_label),
                            onClick = {}, enabled = false,
                            supporting = entity.version,
                        )
                    }
                    entity.lastError?.let { error ->
                        // Not a TvListRow: its supporting text truncates at
                        // 3 lines, cutting off long provider errors. The
                        // detail column scrolls, so show the full text.
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            androidx.tv.material3.Text(
                                text = stringResource(R.string.last_error_label),
                                style = androidx.tv.material3.MaterialTheme.typography.titleMedium,
                            )
                            androidx.tv.material3.Text(
                                text = error,
                                style = androidx.tv.material3.MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.semantics {
                                    liveRegion = LiveRegionMode.Polite
                                },
                            )
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TvSwitchRow(
                        headline = stringResource(R.string.enabled),
                        checked = entity.enabled,
                        onCheckedChange = { onToggleEnabled(row) },
                        modifier = if (firstFocusRequester != null) {
                            Modifier.focusRequester(firstFocusRequester)
                        } else {
                            Modifier
                        },
                    )
                    TvSwitchRow(
                        headline = stringResource(R.string.default_addon),
                        checked = row.isDefault,
                        onCheckedChange = { onToggleDefault(row) },
                    )
                }
                // Priority order (resolution falls back in this order):
                // the same moveUp/moveDown ops the phone card buttons call.
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val moveUpLabel = stringResource(R.string.move_addon_up, entity.name)
                    val moveDownLabel = stringResource(R.string.move_addon_down, entity.name)
                    com.vayunmathur.library.tv.TvIconButton(
                        onClick = { onMoveUp(row) },
                        icon = { IconArrowUpward() },
                        modifier = Modifier.semantics { contentDescription = moveUpLabel },
                        enabled = canMoveUp,
                    )
                    com.vayunmathur.library.tv.TvIconButton(
                        onClick = { onMoveDown(row) },
                        icon = { IconArrowDownward() },
                        modifier = Modifier.semantics { contentDescription = moveDownLabel },
                        enabled = canMoveDown,
                    )
                }
                if (entity.kind == AddonKind.JS) {
                    val signedIn = isAddonSignedIn(entity.configJson)
                    var username by remember(entity.configJson) {
                        mutableStateOf(configString(entity.configJson, "username") ?: "")
                    }
                    var password by remember(entity.dbId) { mutableStateOf(initialPassword) }
                    var viewableId by remember(entity.configJson) {
                        mutableStateOf(configString(entity.configJson, "viewableId") ?: "")
                    }
                    val passwordFocus = remember { FocusRequester() }
                    var advanceToPassword by remember { mutableStateOf(false) }
                    // TvTextField ends IME editing back on its own pill, so
                    // the Next advance is deferred until editing has ended.
                    LaunchedEffect(advanceToPassword) {
                        if (advanceToPassword) {
                            runCatching { passwordFocus.requestFocus() }
                            advanceToPassword = false
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvListRow(
                            headline = stringResource(R.string.account),
                            onClick = {}, enabled = false,
                            supporting = stringResource(
                                if (signedIn) R.string.signed_in else R.string.not_signed_in,
                            ),
                        )
                        val usernameLabel = stringResource(R.string.username_or_email)
                        val passwordLabel = stringResource(R.string.password)
                        TvTextField(
                            value = username,
                            onValueChange = { username = it },
                            placeholder = usernameLabel,
                            modifier = Modifier.fillMaxWidth().semantics {
                                contentDescription = usernameLabel
                                contentType = ContentType.Username
                            },
                            imeAction = ImeAction.Next,
                            keyboardType = KeyboardType.Email,
                            onSubmit = { advanceToPassword = true },
                        )
                        TvTextField(
                            value = password,
                            onValueChange = { password = it },
                            placeholder = passwordLabel,
                            modifier = Modifier.fillMaxWidth().semantics {
                                contentDescription = passwordLabel
                                contentType = ContentType.Password
                            },
                            imeAction = ImeAction.Done,
                            keyboardType = KeyboardType.Password,
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            focusRequester = passwordFocus,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            TvButton(
                                text = stringResource(
                                    if (signingIn) R.string.signing_in else R.string.sign_in,
                                ),
                                // Stay enabled (focusable) while signing in: a
                                // disabled TV button drops D-pad focus for the
                                // whole login with nowhere to restore it to.
                                // Clicks are ignored while busy instead; the
                                // "Signing in…" label carries the busy state.
                                onClick = {
                                    if (!signingIn) onSignIn(entity.dbId, username.trim(), password)
                                },
                                enabled = username.isNotBlank() && password.isNotBlank(),
                                primary = true,
                            )
                            if (signedIn) {
                                TvButton(
                                    text = stringResource(R.string.sign_out),
                                    onClick = { onSignOut(entity.dbId) },
                                )
                            }
                        }
                        TvButton(
                            text = stringResource(R.string.import_js),
                            onClick = onImportJs,
                            icon = { IconUpload() },
                        )
                        TvListRow(
                            headline = stringResource(R.string.update_js_hint),
                            onClick = {}, enabled = false,
                        )
                        if (entity.addonId.contains("netflix", ignoreCase = true)) {
                            val viewableIdLabel = stringResource(R.string.netflix_title_id)
                            TvTextField(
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
                                placeholder = viewableIdLabel,
                                modifier = Modifier.fillMaxWidth().semantics {
                                    contentDescription = viewableIdLabel
                                },
                                imeAction = ImeAction.Done,
                                keyboardType = KeyboardType.Text,
                            )
                            TvListRow(
                                headline = stringResource(R.string.netflix_title_id_hint),
                                onClick = {}, enabled = false,
                            )
                        }
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TvButton(
                        text = stringResource(R.string.test),
                        onClick = { onTest(row) },
                        enabled = !testing && !refreshing,
                        primary = true,
                    )
                    TvButton(
                        text = stringResource(R.string.refresh),
                        onClick = { onRefresh(row) },
                        enabled = !refreshing && !testing,
                        icon = { IconRefresh() },
                    )
                    TvButton(
                        text = stringResource(R.string.copy_diagnostics),
                        onClick = { onCopyDiagnostics(row) },
                        icon = { IconCopy() },
                    )
                    TvButton(
                        text = stringResource(R.string.remove_addon),
                        onClick = { onRemove(row) },
                        icon = { IconDelete() },
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvListRow(
                        headline = stringResource(R.string.addon_settings),
                        onClick = {}, enabled = false,
                    )
                    val settingsLabel = stringResource(R.string.addon_settings)
                    // Multiline so long config JSON (appKey triples, configUrl,
                    // tokens) can be read and edited whole. ImeAction.Default
                    // lets Enter insert a newline; while editing the D-pad
                    // moves the cursor, and BACK ends editing and returns
                    // focus to the field's pill (TvTextField contract), from
                    // which D-pad reaches Save settings below.
                    TvTextField(
                        value = configDraft,
                        onValueChange = { configDraft = it },
                        placeholder = "{}",
                        modifier = Modifier.fillMaxWidth().semantics {
                            contentDescription = settingsLabel
                        },
                        imeAction = ImeAction.Default,
                        singleLine = false,
                        minLines = 5,
                        maxLines = 10,
                    )
                    TvButton(
                        text = stringResource(R.string.save_settings),
                        onClick = { onSaveConfig(entity.dbId, configDraft) },
                        enabled = configDraft != entity.configJson,
                        primary = true,
                    )
                }
            }
        }
    }
}
