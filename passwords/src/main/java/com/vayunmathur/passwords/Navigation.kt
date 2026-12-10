package com.vayunmathur.passwords

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.OpenSettingsIfRequested
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.passwords.domain.PasskeyLink
import com.vayunmathur.passwords.platform.PasswordsViewModel
import com.vayunmathur.passwords.sync.KdbxPasswordHelper
import com.vayunmathur.passwords.ui.MenuPage
import com.vayunmathur.passwords.ui.PasskeyPage
import com.vayunmathur.passwords.ui.PasswordEditPage
import com.vayunmathur.passwords.ui.PasswordPage
import com.vayunmathur.passwords.ui.PasswordsLoadingScreen
import com.vayunmathur.passwords.ui.SettingsPage
import com.vayunmathur.passwords.ui.dialogs.PasskeyLinkDialog
import com.vayunmathur.passwords.ui.dialogs.ResolveQuarantineDialog
import com.vayunmathur.passwords.ui.dialogs.VaultPasswordDialog
import kotlinx.coroutines.launch

@Composable
fun Navigation(
    passwordsViewModel: PasswordsViewModel,
) {
    val hasLoaded by passwordsViewModel.hasLoaded.collectAsState()
    // Keep vault flows subscribed while Route.Loading is showing so Room emits
    // both tables and flips hasLoaded before MenuPage enters composition.
    LaunchedEffect(passwordsViewModel) {
        launch { passwordsViewModel.passwords.collect {} }
        launch { passwordsViewModel.passkeys.collect {} }
    }
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.Menu },
    )
    // Land on settings when opened from the system App Info page.
    backStack.OpenSettingsIfRequested(Route.Settings)
    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            PasswordsLoadingScreen(
                onOpenSettings = { backStack.add(Route.Settings) },
                onAddPassword = { backStack.add(Route.PasswordEditPage(0)) },
            )
        }
        entry<Route.Menu>(metadata = ListPage()) {
            MenuPage(backStack, passwordsViewModel)
        }
        entry<Route.PasswordPage>(metadata = ListDetailPage() + MorphPage()) {
            PasswordPage(backStack, it.id, passwordsViewModel)
        }
        entry<Route.PasswordEditPage>(metadata = ListDetailPage() + MorphPage()) {
            PasswordEditPage(backStack, it.id, passwordsViewModel)
        }
        entry<Route.PasskeyPage>(metadata = ListDetailPage() + MorphPage()) {
            PasskeyPage(backStack, it.id, passwordsViewModel)
        }
        entry<Route.Settings>(metadata = ListDetailPage()) {
            SettingsPage(backStack, passwordsViewModel)
        }
        entry<Route.VaultPasswordDialog>(metadata = DialogPage()) {
            val context = LocalContext.current
            VaultPasswordDialog(
                onDismiss = { backStack.pop() },
                onSave = { value ->
                    KdbxPasswordHelper(context).storePassphrase(value)
                    backStack.pop()
                },
            )
        }
        entry<Route.ResolveQuarantineDialog>(metadata = DialogPage()) { route ->
            ResolveQuarantineDialog(
                reason = route.reason,
                onConfirm = {
                    passwordsViewModel.resolveQuarantine()
                    backStack.pop()
                },
                onDismiss = { backStack.pop() },
            )
        }
        entry<Route.PasskeyLinkDialog>(metadata = DialogPage()) { route ->
            val passwords by passwordsViewModel.passwords.collectAsState()
            val passkeys by passwordsViewModel.passkeys.collectAsState()
            val messenger = rememberMessenger()
            val noNameText = androidx.compose.ui.res.stringResource(
                com.vayunmathur.passwords.R.string.no_name,
            )
            val linkedTemplate = androidx.compose.ui.res.stringResource(
                com.vayunmathur.passwords.R.string.passkey_linked_message,
            )
            PasskeyLinkDialog(
                passwords = passwords,
                onDismiss = { backStack.pop() },
                onSelect = { password ->
                    val passkey = passkeys.firstOrNull { it.id == route.passkeyId }
                    if (passkey != null) {
                        passwordsViewModel.setPasskeyLink(
                            passkey,
                            PasskeyLink.To(password.syncId),
                        )
                        messenger.show(
                            linkedTemplate.format(password.name.ifBlank { noNameText }),
                        )
                    }
                    backStack.pop()
                },
            )
        }
    }
}
