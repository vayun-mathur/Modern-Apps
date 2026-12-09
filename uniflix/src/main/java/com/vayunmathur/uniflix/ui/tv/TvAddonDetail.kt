package com.vayunmathur.uniflix.ui.tv

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvEmptyState
import com.vayunmathur.library.tv.TvInitialFocus
import com.vayunmathur.library.tv.TvScreenHeader
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.platform.AddonsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val JS_MIME_TYPES = arrayOf("text/javascript", "application/javascript", "text/plain")

/**
 * TV per-addon detail host: owns the ViewModel, the .js update picker and
 * the not-found state, and renders [TvAddonDetailContent] for the row.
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
    // Key on row presence so the request re-runs once the row loads and the
    // Enabled row (first actionable in visual order) is composed.
    TvInitialFocus(firstFocus, key = if (row == null) "loading" else addonDbId)

    if (row == null) {
        Column(Modifier.fillMaxSize()) {
            TvScreenHeader(title = stringResource(R.string.stream_addons))
            TvEmptyState(
                title = stringResource(R.string.addon_not_found),
                action = {
                    TvButton(
                        text = stringResource(UiR.string.back),
                        onClick = { backStack.pop() },
                        modifier = Modifier.focusRequester(firstFocus),
                    )
                },
            )
        }
        return
    }

    TvAddonDetailContent(
        row = row,
        firstFocusRequester = firstFocus,
        signingIn = vm.signingInDbId == row.entity.dbId,
        onToggleEnabled = { vm.setEnabled(it, !it.entity.enabled) },
        onToggleDefault = { if (it.isDefault) vm.clearDefault() else vm.setDefault(it) },
        onTest = { vm.testAddon(it) },
        onRefresh = { vm.refreshManifest(it) },
        onRemove = { vm.remove(it); backStack.pop() },
        // TV has no WebView challenge UI: isTv makes a demanded Arkose
        // challenge land as the phone sign-in guidance in lastError instead.
        onSignIn = { dbId, username, password -> vm.signInAddon(dbId, username, password, isTv = true) },
        onSignOut = { vm.signOutAddon(it) },
        onImportJs = importJs,
        onSaveConfig = { dbId, config -> vm.updateConfig(dbId, config) },
        onCopyDiagnostics = { vm.copyAddonDiagnostics(it) },
        onMoveUp = { vm.moveUp(rows, it) },
        onMoveDown = { vm.moveDown(rows, it) },
        canMoveUp = rows.indexOfFirst { it.entity.dbId == addonDbId } > 0,
        canMoveDown = rows.indexOfFirst { it.entity.dbId == addonDbId }
            .let { index -> index in 0 until rows.lastIndex },
        refreshing = vm.refreshing,
        testing = vm.testingDbId == addonDbId,
    )
}
