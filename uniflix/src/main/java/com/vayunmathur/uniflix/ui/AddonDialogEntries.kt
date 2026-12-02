package com.vayunmathur.uniflix.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.uniflix.Route
import com.vayunmathur.uniflix.platform.AddonsViewModel
import com.vayunmathur.uniflix.ui.dialogs.AddAddonDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val context = LocalContext.current
    val appContext = context.applicationContext
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            // Independent scope: popping the dialog below disposes this
            // composition, so its rememberCoroutineScope would cancel the read.
            CoroutineScope(Dispatchers.Main).launch {
                runCatching {
                    val source = withContext(Dispatchers.IO) {
                        appContext.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
                            ?: error("Could not read file")
                    }
                    vm.addJsPlugin(source)
                }.onFailure {
                    AppMessages.show(appContext.friendlyError(it))
                }
            }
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
        onImportJs = { importLauncher.launch(JS_MIME_TYPES) },
    )
}
