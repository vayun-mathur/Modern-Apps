package com.vayunmathur.uniflix.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.platform.AddonsViewModel

private val JS_MIME_TYPES = arrayOf("text/javascript", "application/javascript", "text/plain")

/**
 * Addon manager: installed URL addons with enable toggle, default star,
 * priority ordering, error badges, and add-by-URL. State lives here; the
 * stateless [AddonsContent] body renders previews without a ViewModel.
 */
@Composable
fun AddonsScreen(
    onBack: () -> Unit,
    onOpenDetail: (addonDbId: Long) -> Unit,
    onAddAddon: () -> Unit = {},
) {
    val vm: AddonsViewModel = viewModel()
    val rows by vm.addons.collectAsState()
    val hasLoaded by vm.hasLoaded.collectAsState()
    val noFilePickerMessage = stringResource(R.string.no_file_picker)

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) vm.importJsFromUri(uri)
    }
    val importJs: () -> Unit = {
        runCatching { importLauncher.launch(JS_MIME_TYPES) }
            .onFailure { AppMessages.show(noFilePickerMessage) }
    }

    AddonsContent(
        rows = rows,
        adding = vm.adding,
        refreshing = vm.refreshing,
        hasLoaded = hasLoaded,
        onBack = onBack,
        onAddClick = onAddAddon,
        onImportJsClick = importJs,
        onToggle = { row -> vm.setEnabled(row, !row.entity.enabled) },
        onSetDefault = { row -> vm.setDefault(row) },
        onClearDefault = { vm.clearDefault() },
        onMoveUp = { row -> vm.moveUp(rows, row) },
        onMoveDown = { row -> vm.moveDown(rows, row) },
        onRemove = { row -> vm.remove(row) },
        onRefresh = { row -> vm.refreshManifest(row) },
        onRefreshAll = { vm.refreshAll() },
        onOpenDetail = onOpenDetail,
    )
}
