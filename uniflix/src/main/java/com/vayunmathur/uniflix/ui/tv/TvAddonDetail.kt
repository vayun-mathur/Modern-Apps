package com.vayunmathur.uniflix.ui.tv

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvEmptyState
import com.vayunmathur.library.tv.TvInitialFocus
import com.vayunmathur.library.tv.TvListRow
import com.vayunmathur.library.tv.TvScreenHeader
import com.vayunmathur.library.tv.TvSwitchRow
import com.vayunmathur.library.tv.TvTextField
import com.vayunmathur.library.tv.tvContentStart
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.library.ui.IconUpload
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.domain.AddonKind
import com.vayunmathur.uniflix.platform.AddonsViewModel
import com.vayunmathur.uniflix.platform.configString
import com.vayunmathur.uniflix.platform.isAddonSignedIn
import com.vayunmathur.uniflix.platform.mergeConfigJson
import com.vayunmathur.uniflix.platform.removeConfigKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val JS_MIME_TYPES = arrayOf("text/javascript", "application/javascript", "text/plain")

/**
 * TV per-addon detail: manifest identity, health, enable/default toggles, test
 * + refresh actions, the opaque settings JSON and remove — same ops as the
 * phone detail, in a column constrained to ~900dp so rows stay readable.
 */
@Composable
fun TvAddonDetailPage(backStack: NavBackStack<TvRoute>, addonDbId: Long) {
    val vm: AddonsViewModel = viewModel()
    val rows by vm.addons.collectAsState()
    val row = rows.firstOrNull { it.entity.dbId == addonDbId }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val noFilePickerMessage = stringResource(R.string.no_file_picker)
    val updateLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val source = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
                        ?: error("Could not read file")
                }
                vm.addJsPlugin(source)
            }.onFailure { AppMessages.show(context.friendlyError(it)) }
        }
    }
    val importJs: () -> Unit = {
        runCatching { updateLauncher.launch(JS_MIME_TYPES) }
            .onFailure { AppMessages.show(noFilePickerMessage) }
    }

    val firstFocus = remember { FocusRequester() }
    TvInitialFocus(firstFocus, key = addonDbId)

    if (row == null) {
        Column(Modifier.fillMaxSize()) {
            TvScreenHeader(title = stringResource(R.string.stream_addons))
            TvEmptyState(
                title = stringResource(R.string.addon_not_found),
                action = { TvButton(text = stringResource(UiR.string.back), onClick = { backStack.pop() }) },
            )
        }
        return
    }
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
                        TvListRow(
                            headline = stringResource(R.string.last_error_label),
                            onClick = {}, enabled = false,
                            supporting = error,
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TvSwitchRow(
                        headline = stringResource(R.string.enabled),
                        checked = entity.enabled,
                        onCheckedChange = { vm.setEnabled(row, !entity.enabled) },
                    )
                    TvSwitchRow(
                        headline = stringResource(R.string.default_addon),
                        checked = row.isDefault,
                        onCheckedChange = {
                            if (row.isDefault) vm.clearDefault() else vm.setDefault(row)
                        },
                    )
                }
                if (entity.kind == AddonKind.JS) {
                    val signedIn = isAddonSignedIn(entity.configJson)
                    var username by remember(entity.configJson) {
                        mutableStateOf(configString(entity.configJson, "username") ?: "")
                    }
                    var password by remember(entity.dbId) { mutableStateOf("") }
                    var viewableId by remember(entity.configJson) {
                        mutableStateOf(configString(entity.configJson, "viewableId") ?: "")
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvListRow(
                            headline = stringResource(R.string.account),
                            onClick = {}, enabled = false,
                            supporting = stringResource(
                                if (signedIn) R.string.signed_in else R.string.not_signed_in,
                            ),
                        )
                        TvTextField(
                            value = username,
                            onValueChange = { username = it },
                            placeholder = stringResource(R.string.username_or_email),
                            modifier = Modifier.fillMaxWidth(),
                            imeAction = ImeAction.Next,
                        )
                        TvTextField(
                            value = password,
                            onValueChange = { password = it },
                            placeholder = stringResource(R.string.password),
                            modifier = Modifier.fillMaxWidth(),
                            imeAction = ImeAction.Done,
                            keyboardType = KeyboardType.Password,
                            visualTransformation = PasswordVisualTransformation(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            TvButton(
                                text = stringResource(
                                    if (vm.signingInDbId == entity.dbId) {
                                        R.string.signing_in
                                    } else {
                                        R.string.sign_in
                                    },
                                ),
                                onClick = { vm.signInAddon(entity.dbId, username, password) },
                                enabled = vm.signingInDbId != entity.dbId &&
                                    username.isNotBlank() && password.isNotBlank(),
                                primary = true,
                            )
                            if (signedIn) {
                                TvButton(
                                    text = stringResource(R.string.sign_out),
                                    onClick = { vm.signOutAddon(entity.dbId) },
                                )
                            }
                        }
                        TvButton(
                            text = stringResource(R.string.import_js),
                            onClick = importJs,
                            icon = { IconUpload() },
                        )
                        TvListRow(
                            headline = stringResource(R.string.update_js_hint),
                            onClick = {}, enabled = false,
                        )
                        if (entity.addonId.contains("netflix", ignoreCase = true)) {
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
                                placeholder = stringResource(R.string.netflix_title_id),
                                modifier = Modifier.fillMaxWidth(),
                                imeAction = ImeAction.Done,
                            )
                            TvListRow(
                                headline = stringResource(R.string.netflix_title_id_hint),
                                onClick = {}, enabled = false,
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton(
                        text = stringResource(R.string.test),
                        onClick = { vm.testAddon(row) },
                        primary = true,
                    )
                    TvButton(
                        text = stringResource(R.string.refresh),
                        onClick = { vm.refreshManifest(row) },
                        icon = { IconRefresh() },
                    )
                    TvButton(
                        text = stringResource(R.string.remove_addon),
                        onClick = { vm.remove(row); backStack.pop() },
                        icon = { IconDelete() },
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvListRow(
                        headline = stringResource(R.string.addon_settings),
                        onClick = {}, enabled = false,
                    )
                    TvTextField(
                        value = configDraft,
                        onValueChange = { configDraft = it },
                        placeholder = "{}",
                        modifier = Modifier.fillMaxWidth(),
                        imeAction = ImeAction.Done,
                    )
                    TvButton(
                        text = stringResource(R.string.save_settings),
                        onClick = { vm.updateConfig(entity.dbId, configDraft) },
                        enabled = configDraft != entity.configJson,
                        primary = true,
                    )
                }
            }
        }
    }
}
