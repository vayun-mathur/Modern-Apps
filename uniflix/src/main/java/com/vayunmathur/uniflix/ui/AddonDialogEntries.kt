package com.vayunmathur.uniflix.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.Route
import com.vayunmathur.uniflix.platform.AddonsViewModel
import com.vayunmathur.uniflix.ui.dialogs.AddAddonDialog

private val JS_MIME_TYPES = arrayOf("text/javascript", "application/javascript", "text/plain")

/** Dialog destinations for uniflix: the add-addon dialog route. */
internal fun EntryProviderScope<Route>.addonDialogEntries(backStack: NavBackStack<Route>) {
    entry<Route.AddAddonDialog>(metadata = DialogPage()) {
        AddAddonDialogHost(backStack)
    }
}

@Composable
private fun AddAddonDialogHost(backStack: NavBackStack<Route>) {
    val vm: AddonsViewModel = viewModel()
    val noFilePickerMessage = stringResource(R.string.no_file_picker)
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            vm.importJsFromUri(uri)
        }
        backStack.pop()
    }
    AddAddonDialog(
        adding = vm.adding,
        onDismiss = { backStack.pop() },
        onConfirm = { url ->
            vm.addByUrl(url)
            backStack.pop()
        },
        onImportJs = {
            runCatching { importLauncher.launch(JS_MIME_TYPES) }
                .onFailure { AppMessages.show(noFilePickerMessage) }
        },
    )
}
