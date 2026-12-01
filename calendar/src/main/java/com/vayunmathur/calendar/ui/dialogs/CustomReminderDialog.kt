package com.vayunmathur.calendar.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import com.vayunmathur.calendar.Route
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.launch

/**
 * The custom-reminder dialog for `Route.EditEvent.CustomReminderDialog`:
 * reports the chosen offset in minutes under [resultKey] (the edit screen's
 * `ResultEffect<Int>`) and pops, like the other EditEvent picker dialogs.
 */
@Composable
fun CustomReminderDialog(backStack: NavBackStack<Route>, resultKey: String) {
    val registry = LocalNavResultRegistry.current
    val scope = rememberCoroutineScope()
    CustomReminderDialogContent(
        onDismiss = { backStack.pop() },
        onConfirm = { minutes ->
            scope.launch { registry.dispatchResult(resultKey, minutes) }
            backStack.pop()
        },
    )
}
