package com.vayunmathur.passwords

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.OpenSettingsIfRequested
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.passwords.platform.PasswordsViewModel
import com.vayunmathur.passwords.ui.MenuPage
import com.vayunmathur.passwords.ui.PasskeyPage
import com.vayunmathur.passwords.ui.PasswordEditPage
import com.vayunmathur.passwords.ui.PasswordPage
import com.vayunmathur.passwords.ui.PasswordsLoadingScreen
import com.vayunmathur.passwords.ui.SettingsPage
import com.vayunmathur.passwords.ui.VaultDetailPlaceholder
import com.vayunmathur.passwords.ui.dialogs.PasskeyLinkDialogRoute
import com.vayunmathur.passwords.ui.dialogs.ResolveQuarantineDialog
import com.vayunmathur.passwords.ui.dialogs.VaultPasswordDialogRoute
import kotlinx.coroutines.launch

@Composable
fun Navigation(passwordsViewModel: PasswordsViewModel) {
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
        entry<Route.Menu>(metadata = ListPage(detailPlaceholder = { VaultDetailPlaceholder() })) {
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
            VaultPasswordDialogRoute(backStack)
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
            PasskeyLinkDialogRoute(backStack, route.passkeyId, passwordsViewModel)
        }
    }
}
