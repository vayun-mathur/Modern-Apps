package com.vayunmathur.uniflix.ui.tv

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.library.tv.TvBadge
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvDialog
import com.vayunmathur.library.tv.TvEmptyState
import com.vayunmathur.library.tv.TvGrid
import com.vayunmathur.library.tv.TvIconButton
import com.vayunmathur.library.tv.TvInfoCard
import com.vayunmathur.library.tv.TvInitialFocus
import com.vayunmathur.library.tv.TvScreenHeader
import com.vayunmathur.library.tv.TvTextField
import com.vayunmathur.library.tv.tvFullWidth
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.library.ui.IconUpload
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.domain.AddonKind
import com.vayunmathur.uniflix.platform.AddonRow
import com.vayunmathur.uniflix.platform.isAddonSignedIn
import com.vayunmathur.uniflix.platform.AddonsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val JS_MIME_TYPES = arrayOf("text/javascript", "application/javascript", "text/plain")

/**
 * TV addon manager: a 2-column grid of full-information addon cards (name,
 * URL/version subtitle, last-error description, Default/Disabled/Error
 * badges), opening the addon detail on CENTER. Header actions add by URL and
 * import a .js plugin, mirroring the phone manager.
 */
@Composable
fun TvAddonsTab(
    onOpenDetail: (addonDbId: Long) -> Unit,
    onAddAddon: () -> Unit = {},
    vm: AddonsViewModel = viewModel(),
) {
    val rows by vm.addons.collectAsState()
    val hasLoaded by vm.hasLoaded.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val importLauncher = rememberLauncherForActivityResult(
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
            }.onFailure {
                AppMessages.show(context.friendlyError(it))
            }
        }
    }
    val noFilePicker = stringResource(R.string.no_file_picker)
    val importJs: () -> Unit = {
        // Some TVs ship no document picker: OpenDocument then has no
        // activity to resolve to, so fail with an explanation, not a crash.
        runCatching { importLauncher.launch(JS_MIME_TYPES) }
            .onFailure { AppMessages.show(noFilePicker) }
    }

    val firstFocus = remember { FocusRequester() }
    val gridRestorer = rememberTvFocusRestorer(
        itemKeys = rows.map { "addon-${it.entity.dbId}" },
        firstKey = rows.firstOrNull()?.let { "addon-${it.entity.dbId}" },
    )

    TvScreenHeader(
        title = stringResource(R.string.stream_addons),
        actions = {
            val refreshLabel = stringResource(R.string.refresh)
            val importLabel = stringResource(R.string.import_js)
            val addLabel = stringResource(R.string.add_addon)
            TvIconButton(
                onClick = { vm.refreshAll() },
                icon = { IconRefresh() },
                modifier = Modifier.semantics { contentDescription = refreshLabel },
                enabled = !vm.refreshing,
            )
            TvIconButton(
                onClick = importJs, icon = { IconUpload() },
                modifier = Modifier.semantics { contentDescription = importLabel },
                enabled = !vm.adding && !vm.refreshing,
            )
            TvIconButton(
                onClick = onAddAddon, icon = { IconAdd() },
                modifier = Modifier.semantics { contentDescription = addLabel },
            )
        },
    )
    if (!hasLoaded && rows.isEmpty()) {
        return
    }
    if (rows.isEmpty()) {
        TvInitialFocus(firstFocus, key = "empty")
        TvEmptyState(
            title = stringResource(R.string.no_addons_yet),
            action = {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton(
                        text = stringResource(R.string.add_addon),
                        onClick = onAddAddon,
                        modifier = Modifier.focusRequester(firstFocus),
                        icon = { IconAdd() },
                        primary = true,
                    )
                    TvButton(
                        text = stringResource(R.string.import_js),
                        onClick = importJs,
                        icon = { IconUpload() },
                    )
                }
            },
        )
    } else {
        TvGrid(columns = 2) {
            items(rows, key = { "addon-${it.entity.dbId}" }) { row ->
                TvAddonCard(
                    row = row,
                    modifier = Modifier.tvGridFocus("addon-${row.entity.dbId}", gridRestorer),
                    onOpenDetail = { onOpenDetail(row.entity.dbId) },
                    onFocus = { gridRestorer.record("addon-${row.entity.dbId}") },
                )
            }
            tvFullWidth(key = "end-anchor") {}
        }
    }
}

/** One addon as a full-information card: name, URL/version, error, badges. */
@Composable
internal fun TvAddonCard(
    row: AddonRow,
    modifier: Modifier = Modifier,
    onOpenDetail: () -> Unit,
    onFocus: (() -> Unit)? = null,
) {
    val entity = row.entity
    TvInfoCard(
        title = entity.name,
        onClick = onOpenDetail,
        modifier = modifier,
        onFocus = onFocus,
        subtitle = listOfNotNull(
            entity.baseUrl.ifBlank { entity.manifestUrl.ifBlank { null } },
            entity.version.ifBlank { null }?.let { "v$it" },
        ).joinToString("  •  ").ifBlank { null },
        description = entity.lastError,
        // Addon errors are persisted provider text (capped at 280 chars),
        // including the Max Arkose phone-sign-in guidance TV users must
        // act on. The default 2-line cap truncates that guidance, so let
        // the error run in full; the stored cap bounds the card height.
        descriptionLines = Int.MAX_VALUE,
        badges = {
            if (row.isDefault) TvBadge(text = stringResource(R.string.default_addon_short))
            if (!entity.enabled) TvBadge(text = stringResource(R.string.disabled))
            if (entity.lastError != null) TvBadge(text = stringResource(R.string.error_badge))
            if (entity.kind == AddonKind.JS) TvBadge(text = stringResource(R.string.js_plugin))
            if (entity.kind == AddonKind.JS) {
                TvBadge(
                    text = stringResource(
                        if (isAddonSignedIn(entity.configJson)) {
                            R.string.signed_in
                        } else {
                            R.string.not_signed_in
                        },
                    ),
                )
            }
        },
    )
}

/** Add-by-URL dialog: a D-pad text field plus Import .js / Add / Cancel. */
@Composable
internal fun TvAddAddonDialog(
    adding: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    onImportJs: () -> Unit,
) {
    var url by remember { mutableStateOf("") }
    val urlFocus = remember { FocusRequester() }
    TvInitialFocus(urlFocus)
    TvDialog(
        title = stringResource(R.string.add_addon),
        onDismissRequest = onDismiss,
        body = stringResource(R.string.addon_url_example),
        content = {
            TvTextField(
                value = url,
                onValueChange = { url = it },
                placeholder = stringResource(R.string.addon_url_hint),
                imeAction = ImeAction.Done,
                keyboardType = KeyboardType.Uri,
                focusRequester = urlFocus,
            )
            TvButton(
                text = stringResource(R.string.import_js),
                onClick = onImportJs,
                enabled = !adding,
            )
            if (adding) {
                androidx.tv.material3.Text(
                    text = stringResource(R.string.loading),
                    style = androidx.tv.material3.MaterialTheme.typography.bodyLarge,
                    color = androidx.tv.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        buttons = {
            TvButton(
                text = stringResource(UiR.string.cancel),
                onClick = onDismiss,
                enabled = !adding,
            )
            TvButton(
                text = stringResource(UiR.string.add),
                onClick = { onConfirm(url.trim()) },
                enabled = !adding && url.isNotBlank(),
                primary = true,
            )
        },
    )
}

