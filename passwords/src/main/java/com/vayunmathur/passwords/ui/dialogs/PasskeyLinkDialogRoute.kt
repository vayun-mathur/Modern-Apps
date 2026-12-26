package com.vayunmathur.passwords.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.passwords.R
import com.vayunmathur.passwords.Route
import com.vayunmathur.passwords.domain.PasskeyLink
import com.vayunmathur.passwords.platform.PasswordsViewModel

/** Route host for [PasskeyLinkDialog] bound to [PasswordsViewModel]. */
@Composable
fun PasskeyLinkDialogRoute(
    backStack: NavBackStack<Route>,
    passkeyId: Long,
    passwordsViewModel: PasswordsViewModel,
) {
    val passwords by passwordsViewModel.passwords.collectAsState()
    val passkeys by passwordsViewModel.passkeys.collectAsState()
    val noNameText = stringResource(R.string.no_name)
    val linkedTemplate = stringResource(R.string.passkey_linked_message)
    PasskeyLinkDialog(
        passwords = passwords,
        onDismiss = { backStack.pop() },
        onSelect = { password ->
            val passkey = passkeys.firstOrNull { it.id == passkeyId }
            if (passkey != null) {
                passwordsViewModel.setPasskeyLink(passkey, PasskeyLink.To(password.syncId))
                // Post through AppMessages rather than rememberMessenger() so the snackbar
                // survives popping this dialog route immediately below.
                AppMessages.show(linkedTemplate.format(password.name.ifBlank { noNameText }))
            }
            backStack.pop()
        },
    )
}
