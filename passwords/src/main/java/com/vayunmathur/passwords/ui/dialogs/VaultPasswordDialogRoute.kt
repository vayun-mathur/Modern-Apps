package com.vayunmathur.passwords.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.passwords.Route
import com.vayunmathur.passwords.sync.KdbxPasswordHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Route host for [VaultPasswordDialog] that stores the passphrase on IO before popping. */
@Composable
fun VaultPasswordDialogRoute(backStack: NavBackStack<Route>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    VaultPasswordDialog(
        onDismiss = { backStack.pop() },
        onSave = { value ->
            scope.launch {
                withContext(Dispatchers.IO) {
                    KdbxPasswordHelper(context).storePassphrase(value)
                }
                KdbxPasswordHelper.notifyChanged()
                backStack.pop()
            }
        },
    )
}
