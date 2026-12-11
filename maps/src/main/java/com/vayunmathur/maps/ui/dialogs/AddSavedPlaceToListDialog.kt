package com.vayunmathur.maps.ui.dialogs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.IconList
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.maps.R
import com.vayunmathur.maps.Route
import com.vayunmathur.maps.data.SavedPlace
import com.vayunmathur.maps.platform.SavedPlacesViewModel

/**
 * Add-to-list dialog for one saved place, hosted as the
 * `Route.AddSavedPlaceToListDialog` destination (`DialogPage()`). The
 * place identity travels in the route and the offered lists come from the
 * saved-places ViewModel; picking (or creating) a list applies through the
 * ViewModel and pops — no result needs to travel back.
 */
@Composable
fun AddSavedPlaceToListDialog(
    backStack: NavBackStack<Route>,
    viewModel: SavedPlacesViewModel,
    route: Route.AddSavedPlaceToListDialog,
) {
    val lists by viewModel.lists.collectAsState()
    val place = SavedPlace(route.name, route.lat, route.lon)
    AddSavedPlaceToListDialogContent(
        lists = lists.keys.toList(),
        onDismiss = { backStack.pop() },
        onPick = { listName ->
            viewModel.addToList(listName, place)
            backStack.pop()
        },
        onCreateAndAdd = { listName ->
            viewModel.createList(listName)
            viewModel.addToList(listName, place)
            backStack.pop()
        },
    )
}

/** The stateless list picker, rendered directly by screenshot captures and tests. */
@Composable
internal fun AddSavedPlaceToListDialogContent(
    lists: List<String>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
    onCreateAndAdd: (String) -> Unit,
) {
    var newName by rememberSaveable { mutableStateOf("") }
    val createAndAdd = {
        val trimmed = newName.trim()
        if (trimmed.isNotEmpty()) onCreateAndAdd(trimmed)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(onClick = createAndAdd, enabled = newName.isNotBlank()) {
                Text(stringResource(UiR.string.create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.cancel)) }
        },
        title = { Text(stringResource(R.string.saved_action_add_to_list)) },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                lists.forEach { name ->
                    SettingsRow(title = name, leadingContent = { IconList() }, onClick = { onPick(name) })
                }
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text(stringResource(R.string.saved_lists_new)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { createAndAdd() }),
                )
            }
        },
    )
}
