package com.vayunmathur.taxi.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.taxi.R
import com.vayunmathur.taxi.Route
import com.vayunmathur.taxi.data.AddCardResult
import com.vayunmathur.taxi.data.CancelResult
import com.vayunmathur.taxi.network.lyft.LyftProvider
import com.vayunmathur.taxi.ui.dialogs.AddCardDialog
import com.vayunmathur.taxi.ui.dialogs.CancelResultDialog
import com.vayunmathur.taxi.ui.dialogs.CancelRideDialog
import com.vayunmathur.taxi.ui.dialogs.SignOutDialog
import kotlinx.coroutines.launch

/** Result key: the Lyft account changed (signed out, or a card was added). */
const val RESULT_ACCOUNTS_CHANGED = "taxi.accounts-changed"

/**
 * Result key: a cancel attempt finished. The value is `<outcome>:<message>`
 * (`done`, `failed` or `unsupported`), matching `Route.CancelResultDialog`.
 */
const val RESULT_RIDE_CANCEL_ATTEMPT = "taxi.ride-cancel-attempt"

/**
 * Dialog destinations for taxi: every dialog is a [Route] with
 * `DialogPage()` metadata and its identity in the route arguments, never
 * `show…` state in the screen that asked. The entries own the provider
 * calls and report back through the result registry so the screen
 * underneath reloads.
 */
fun EntryProviderScope<Route>.dialogEntries(backStack: NavBackStack<Route>) {
    entry<Route.SignOutDialog>(metadata = DialogPage()) {
        SignOutDialogHost(backStack)
    }
    entry<Route.AddCardDialog>(metadata = DialogPage()) {
        AddCardDialogHost(backStack)
    }
    entry<Route.CancelRideDialog>(metadata = DialogPage()) { route ->
        CancelRideDialogHost(backStack, route)
    }
    entry<Route.CancelResultDialog>(metadata = DialogPage()) { route ->
        CancelResultDialog(
            outcome = route.outcome,
            message = route.message,
            onDismiss = { backStack.pop() },
        )
    }
}

@Composable
private fun SignOutDialogHost(backStack: NavBackStack<Route>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val provider = remember { LyftProvider(context.applicationContext) }
    val registry = LocalNavResultRegistry.current
    var signingOut by remember { mutableStateOf(false) }
    SignOutDialog(
        signingOut = signingOut,
        onDismiss = { backStack.pop() },
        onConfirm = {
            signingOut = true
            scope.launch {
                provider.signOut()
                registry.dispatchResult(RESULT_ACCOUNTS_CHANGED, "signed-out")
                backStack.pop()
            }
        },
    )
}

@Composable
private fun AddCardDialogHost(backStack: NavBackStack<Route>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val provider = remember { LyftProvider(context.applicationContext) }
    val registry = LocalNavResultRegistry.current
    val addCardUnsupportedMessage = stringResource(R.string.add_card_unsupported)
    var addingCard by remember { mutableStateOf(false) }
    var addCardError by remember { mutableStateOf<String?>(null) }
    AddCardDialog(
        adding = addingCard,
        error = addCardError,
        onDismiss = { if (!addingCard) backStack.pop() },
        onSubmit = { card, makeDefault ->
            addingCard = true
            addCardError = null
            scope.launch {
                when (val result = provider.addCard(card, makeDefault)) {
                    is AddCardResult.Success -> {
                        registry.dispatchResult(RESULT_ACCOUNTS_CHANGED, "card-added")
                        backStack.pop()
                    }
                    is AddCardResult.Failed -> {
                        addCardError = result.message
                        addingCard = false
                    }
                    AddCardResult.Unsupported -> {
                        addCardError = addCardUnsupportedMessage
                        addingCard = false
                    }
                }
            }
        },
    )
}

@Composable
private fun CancelRideDialogHost(
    backStack: NavBackStack<Route>,
    route: Route.CancelRideDialog,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val provider = remember { LyftProvider(context.applicationContext) }
    val registry = LocalNavResultRegistry.current
    var cancelling by remember { mutableStateOf(false) }
    CancelRideDialog(
        cancelling = cancelling,
        onDismiss = { if (!cancelling) backStack.pop() },
        onConfirm = {
            if (cancelling) return@CancelRideDialog
            cancelling = true
            scope.launch {
                registry.dispatchResult(RESULT_RIDE_CANCEL_ATTEMPT, "started:")
                val result = provider.cancelRide(route.rideId)
                val (outcome, message) =
                    when (result) {
                        is CancelResult.Done -> "done" to result.message
                        is CancelResult.Failed -> "failed" to result.message
                        CancelResult.Unsupported -> "unsupported" to ""
                    }
                registry.dispatchResult(RESULT_RIDE_CANCEL_ATTEMPT, "$outcome:$message")
                backStack.pop()
                backStack.add(Route.CancelResultDialog(route.rideId, outcome, message))
            }
        },
    )
}
