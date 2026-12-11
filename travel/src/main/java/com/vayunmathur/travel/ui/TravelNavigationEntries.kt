package com.vayunmathur.travel.ui

import androidx.compose.runtime.rememberCoroutineScope
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.travel.Route
import com.vayunmathur.travel.ui.dialogs.DatePickerDialogContent
import com.vayunmathur.travel.ui.dialogs.DateRangeDialogContent
import com.vayunmathur.travel.ui.dialogs.DateRangeSelection
import com.vayunmathur.travel.ui.dialogs.PassengerPickerDialogContent
import kotlinx.coroutines.launch

/** Dialog route entries registered by `Navigation` for date, range, and passenger pickers. */
internal fun EntryProviderScope<Route>.travelDialogEntries(backStack: NavBackStack<Route>) {
    entry<Route.DatePickerDialog>(metadata = DialogPage()) { route ->
        val registry = LocalNavResultRegistry.current
        val scope = rememberCoroutineScope()
        DatePickerDialogContent(
            initialDate = route.initialDate,
            minDate = route.minDate,
            maxDate = route.maxDate,
            onDismiss = { backStack.pop() },
            onConfirm = { picked ->
                scope.launch { registry.dispatchResult(route.key, picked) }
                backStack.pop()
            },
        )
    }
    entry<Route.DateRangeDialog>(metadata = DialogPage()) { route ->
        val registry = LocalNavResultRegistry.current
        val scope = rememberCoroutineScope()
        DateRangeDialogContent(
            startLabel = route.startLabel,
            endLabel = route.endLabel,
            start = route.start,
            end = route.end,
            minDate = route.minDate,
            allowSameDay = route.allowSameDay,
            onDismiss = { backStack.pop() },
            onConfirm = { start, end ->
                scope.launch { registry.dispatchResult(route.key, DateRangeSelection(start, end)) }
                backStack.pop()
            },
        )
    }
    entry<Route.PassengerPickerDialog>(metadata = DialogPage()) { route ->
        val registry = LocalNavResultRegistry.current
        val scope = rememberCoroutineScope()
        PassengerPickerDialogContent(
            mix =
                PassengerMix(
                    adults = route.adults,
                    childAges = route.childAges,
                    infantsInSeat = route.infantsInSeat,
                    infantsOnLap = route.infantsOnLap,
                ),
            onDone = { picked ->
                scope.launch { registry.dispatchResult(route.key, picked) }
                backStack.pop()
            },
            onCancel = { backStack.pop() },
        )
    }
}
