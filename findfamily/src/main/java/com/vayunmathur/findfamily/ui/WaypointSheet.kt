package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.Route
import com.vayunmathur.findfamily.platform.FindFamilyViewModel
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.NavBackStack

/**
 * Sheet destination for one waypoint (`Route.WaypointSheet`), shown over
 * the map. The route argument is the selection (0 = create a new place);
 * the editable form state itself (name / range / coordinate) lives in
 * `MapPageState` and is prefilled by `beginCreateWaypoint` /
 * `beginEditWaypoint` before this destination is pushed.
 *
 * The coordinate follows the map centre while the sheet is open (the map
 * underneath keeps reporting its dragged centre for the selected
 * waypoint), matching the previous in-page editor.
 */
@Composable
fun WaypointSheet(
    backStack: NavBackStack<Route>,
    ffViewModel: FindFamilyViewModel,
    waypointId: Long,
) {
    val waypointName by ffViewModel.waypointName.collectAsState()
    val waypointRange by ffViewModel.waypointRange.collectAsState()
    val waypoints by ffViewModel.waypoints.collectAsState()
    val existing = waypoints.firstOrNull { it.id == waypointId }

    // Saving a place is alert-relevant (arrivals/departures are announced
    // from it), so notifications are requested contextually here — at the
    // first saved place, not at startup. Denial leaves the place unsaved
    // and explains, rather than saving an alert that can never announce.
    val messenger = rememberMessenger()
    val notificationsDeniedMessage = stringResource(R.string.notifications_denied)
    val ensureNotifications = rememberNotificationPermissionAction {
        messenger.show(notificationsDeniedMessage)
    }

    Dialog(onDismissRequest = { backStack.pop() }) {
        WaypointSheetContent(
            name = waypointName,
            range = waypointRange,
            showDelete = waypointId != 0L && existing != null,
            onNameChange = { ffViewModel.mapState.setWaypointName(it) },
            onRangeChange = { ffViewModel.mapState.setWaypointRange(it) },
            onCancel = { backStack.pop() },
            onSave = {
                ensureNotifications {
                    if (ffViewModel.mapState.saveCurrentWaypoint(waypointId)) {
                        backStack.pop()
                    }
                }
            },
            onDelete = {
                if (existing != null) {
                    ffViewModel.deleteWaypoint(existing)
                    backStack.pop()
                }
            },
        )
    }
}

/** Stateless waypoint form: the route entry supplies the form values and callbacks. */
@Composable
internal fun WaypointSheetContent(
    name: String,
    range: String,
    showDelete: Boolean,
    onNameChange: (String) -> Unit,
    onRangeChange: (String) -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    Card {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                name,
                onNameChange,
                Modifier.fillMaxWidth(),
                isError = name.isBlank(),
                supportingText = if (name.isBlank()) {
                    { Text(stringResource(R.string.waypoint_name_blank_error)) }
                } else null,
            )
            OutlinedTextField(
                range,
                onRangeChange,
                Modifier.fillMaxWidth(),
                suffix = { Text(stringResource(R.string.waypoint_range_suffix)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                isError = range.toDoubleOrNull() == null,
                supportingText = if (range.toDoubleOrNull() == null) {
                    { Text(stringResource(R.string.waypoint_range_error)) }
                } else null,
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onCancel,
                    Modifier.weight(1f),
                ) { Text(stringResource(android.R.string.cancel)) }
                Button(
                    onSave,
                    Modifier.weight(1f),
                ) { Text(stringResource(android.R.string.ok)) }
            }
            if (showDelete) {
                OutlinedButton(
                    onDelete,
                    Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.delete_place_content_description)) }
            }
        }
    }
    }
