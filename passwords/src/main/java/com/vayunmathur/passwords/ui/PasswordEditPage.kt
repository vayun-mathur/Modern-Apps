package com.vayunmathur.passwords.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.passwords.Route
import com.vayunmathur.passwords.data.Password
import com.vayunmathur.passwords.platform.PasswordEditUiState
import com.vayunmathur.passwords.platform.PasswordsViewModel

@Composable
fun PasswordEditPage(
    backStack: NavBackStack<Route>,
    id: Long,
    viewModel: PasswordsViewModel,
) {
    val pass by viewModel.passwordState(id) { Password() }
    LaunchedEffect(id, pass) {
        viewModel.initDraft(pass)
    }
    // Leaving the edit route (top-bar back, system back, or switching items)
    // must discard any unsaved draft so abandoned secrets do not persist in
    // memory or re-appear the next time Add or this entry is opened.
    DisposableEffect(id) {
        onDispose { viewModel.clearDraft() }
    }
    val draft by viewModel.draft.collectAsState()
    PasswordEditScreen(
        state = PasswordEditUiState(saved = pass, draft = draft),
        actions = viewModel,
        onBack = { backStack.pop() },
        onCreated = { newId ->
            if (backStack.backStack.lastOrNull() == Route.PasswordEditPage(id)) {
                backStack.setLast(Route.PasswordPage(newId))
            }
        },
    )
}
