package com.vayunmathur.maps.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.maps.R
import com.vayunmathur.maps.Route
import com.vayunmathur.maps.ui.stopNavigation

/**
 * End-trip confirmation, hosted as the `Route.EndTripDialog` destination
 * (`DialogPage()`) over `Route.Navigating`. Confirming stops the guidance
 * session and the foreground service, then pops the Navigating entry —
 * ConfirmDialog dismisses itself first (its confirm runs onDismiss, which
 * pops this destination, before onConfirm), so onConfirm only ends the trip.
 */
@Composable
fun EndTripDialog(backStack: NavBackStack<Route>) {
    val context = LocalContext.current
    EndTripDialogContent(
        onConfirm = {
            stopNavigation(context)
            if (backStack.backStack.lastOrNull() is Route.Navigating) backStack.pop()
        },
        onDismiss = { backStack.pop() },
    )
}

/** The stateless confirmation, rendered directly by screenshot captures and tests. */
@Composable
internal fun EndTripDialogContent(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.nav_end_confirm_title),
        message = stringResource(R.string.nav_end_confirm_message),
        confirmLabel = stringResource(R.string.nav_action_end),
        dismissLabel = stringResource(UiR.string.cancel),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
