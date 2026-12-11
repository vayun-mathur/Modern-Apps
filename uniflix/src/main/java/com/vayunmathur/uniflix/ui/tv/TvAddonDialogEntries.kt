package com.vayunmathur.uniflix.ui.tv

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.platform.AddonsViewModel

private val JS_MIME_TYPES = arrayOf("text/javascript", "application/javascript", "text/plain")

/** Dialog destinations for TV uniflix: the add-addon dialog route. */
internal fun EntryProviderScope<TvRoute>.tvAddonDialogEntries(backStack: NavBackStack<TvRoute>) {
    entry<TvRoute.AddAddonDialog>(metadata = DialogPage()) {
        TvAddAddonDialogHost(backStack)
    }
}

@Composable
private fun TvAddAddonDialogHost(backStack: NavBackStack<TvRoute>) {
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
    var submitted by remember { mutableStateOf(false) }
    // Keep the dialog open while the add runs so its `adding` state (and
    // failure) is visible in place; close only once the add settles.
    LaunchedEffect(vm.adding) {
        if (submitted && !vm.adding) backStack.pop()
    }
    TvAddAddonDialog(
        adding = vm.adding,
        onDismiss = { backStack.pop() },
        onConfirm = { url ->
            submitted = true
            vm.addByUrl(url)
        },
        onImportJs = {
            runCatching { importLauncher.launch(JS_MIME_TYPES) }
                .onFailure { AppMessages.show(noFilePickerMessage) }
        },
    )
}
