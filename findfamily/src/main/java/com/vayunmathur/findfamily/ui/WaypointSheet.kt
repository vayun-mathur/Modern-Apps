package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.Route
import com.vayunmathur.findfamily.platform.FindFamilyViewModel
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.NavBackStack

/**
 * Bottom-panel content for one waypoint (`Route.WaypointSheet`, an
 * `OverlayPage` route). The route
 * argument is the selection (0 = create a new place); the editable form
 * state itself (name / range / coordinate) lives in `MapPageState` and is
 * prefilled by `beginCreateWaypoint` / `beginEditWaypoint` before this
 * route is pushed. The navigation layer delivers it into the one
 * persistent map host's bottom panel, not a dialog, and back returns
 * the panel to the family list.
 *
 * The coordinate follows the map centre while the panel is open (the map
 * behind the panel keeps reporting its dragged centre for the selected
 * waypoint), so a saved place can be moved by dragging the map.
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

/** Stateless waypoint form: the bottom-panel host supplies the form values and callbacks. */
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
    val validRange = range.toDoubleOrNull()?.let { it.isFinite() && it > 0.0 } == true
    val canSave = name.isNotBlank() && validRange
    Column(
        // Bottom is the panel's single owned inset: navigation-bar
        // clearance + 16.dp design (see sheetBottomPadding in
        // FamilyListSheet.kt). The sheet itself pads nothing inside.
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = sheetBottomPadding(16.dp)),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
            OutlinedTextField(
                name,
                onNameChange,
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(UiR.string.name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                isError = name.isBlank(),
                supportingText = if (name.isBlank()) {
                    { Text(stringResource(R.string.waypoint_name_blank_error)) }
                } else null,
            )
            OutlinedTextField(
                range,
                onRangeChange,
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.waypoint_range_label)) },
                suffix = { Text(stringResource(R.string.waypoint_range_suffix)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { if (canSave) onSave() }),
                isError = !validRange,
                supportingText = if (!validRange) {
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
                ) { Text(stringResource(android.R.string.cancel), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                Button(
                    onSave,
                    Modifier.weight(1f),
                    enabled = canSave,
                ) { Text(stringResource(android.R.string.ok), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            if (showDelete) {
                OutlinedButton(
                    onDelete,
                    Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.delete_place_content_description), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
    }
}
