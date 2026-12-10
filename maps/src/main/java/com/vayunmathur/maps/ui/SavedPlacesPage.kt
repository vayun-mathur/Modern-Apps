package com.vayunmathur.maps.ui
import com.vayunmathur.maps.data.string

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconList
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.maps.R
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.maps.Route
import com.vayunmathur.maps.data.SavedPlace
import com.vayunmathur.maps.platform.SavedPlacesViewModel

/**
 * Saved-places screen (P6): view / edit / remove the user's saved places. The
 * flat starred list (rename, add-to-list, remove), and named lists (create,
 * delete, remove members). Built from the shared `library/ui` settings
 * components (no raw Scaffold); all edits go through [SavedPlacesViewModel].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SavedPlacesPage(backStack: NavBackStack<Route>, viewModel: SavedPlacesViewModel) {
    val saved by viewModel.saved.collectAsState()
    val lists by viewModel.lists.collectAsState()

    // Every dialog on this page is a route destination: the row actions push
    // Route.…Dialog entries (DialogPage() hosts in Navigation) carrying the
    // place identity, and those hosts apply through the ViewModel — no
    // rename/add-to-list/create target state lives in this screen.
    SavedPlacesContent(
        saved = saved,
        lists = lists,
        backStack = backStack,
        onRename = { place ->
            backStack.add(Route.RenameSavedPlaceDialog(place.name, place.lat, place.lon))
        },
        onAddToList = { place ->
            backStack.add(Route.AddSavedPlaceToListDialog(place.name, place.lat, place.lon))
        },
        onRemove = { viewModel.removeSaved(it) },
        onCreateList = { backStack.add(Route.CreateSavedListDialog) },
        onDeleteList = { viewModel.deleteList(it) },
        onRemoveFromList = { name, place -> viewModel.removeFromList(name, place) },
    )
}

/**
 * The stateless saved-places list (also rendered by screenshot captures).
 * [backStack] only feeds the scaffold's back handling; dialog pushes go
 * through the callbacks.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SavedPlacesContent(
    saved: List<SavedPlace>,
    lists: Map<String, List<SavedPlace>>,
    backStack: NavBackStack<Route>,
    onRename: (SavedPlace) -> Unit,
    onAddToList: (SavedPlace) -> Unit,
    onRemove: (SavedPlace) -> Unit,
    onCreateList: () -> Unit,
    onDeleteList: (String) -> Unit,
    onRemoveFromList: (String, SavedPlace) -> Unit,
) {
    AppScaffold(
        title = stringResource(R.string.saved_places_title),
        backStack = backStack,
    ) { padding ->
        // One bounded LazyColumn for the whole page: section headers and the
        // "new list" row are single items, the flat saved places and every
        // named list's members are lazy items with stable keys, so a long
        // library scrolls without composing every row. fillMaxSize keeps the
        // height bounded (required for lazy measurement, incl. in tests).
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
        LazyColumn(
            Modifier.fillMaxSize(),
        ) {
            // --- Flat saved list ---
            item(key = "saved-header") {
                SettingsSection(title = stringResource(UiR.string.saved)) {}
            }
            if (saved.isEmpty()) {
                item(key = "saved-empty") {
                    SettingsRow(
                        title = stringResource(R.string.saved_list_empty),
                        enabled = false,
                    )
                }
            } else {
                items(saved, key = { place -> "saved/${place.name}/${place.lat}/${place.lon}" }) { place ->
                    SavedPlaceRow(
                        place = place,
                        onRename = { onRename(place) },
                        onAddToList = { onAddToList(place) },
                        onRemove = { onRemove(place) },
                    )
                }
            }

            // --- Named lists ---
            item(key = "lists-header") {
                SettingsSection(title = stringResource(R.string.saved_lists_header)) {}
            }
            item(key = "lists-new") {
                SettingsRow(
                    title = stringResource(R.string.saved_lists_new),
                    leadingContent = { IconAdd() },
                    onClick = onCreateList,
                )
            }
            lists.forEach { (name, places) ->
                item(key = "list/$name") {
                    SettingsRow(
                        title = name,
                        supportingText = androidx.compose.ui.res.pluralStringResource(
                            R.plurals.saved_list_count, places.size, places.size
                        ),
                        leadingContent = { IconList() },
                        trailingContent = {
                            IconButton(onClick = { onDeleteList(name) }) { IconDelete() }
                        },
                    )
                }
                items(places, key = { place -> "member/$name/${place.name}/${place.lat}/${place.lon}" }) { place ->
                    SettingsRow(
                        title = place.name,
                        modifier = Modifier.padding(start = 16.dp),
                        leadingContent = { IconStar() },
                        trailingContent = {
                            IconButton(onClick = { onRemoveFromList(name, place) }) { IconClose() }
                        },
                    )
                }
            }
        }
        }
    }

}

@Composable
private fun SavedPlaceRow(
    place: SavedPlace,
    onRename: () -> Unit,
    onAddToList: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    SettingsRow(
        modifier = modifier,
        title = place.name,
        leadingContent = { IconStar() },
        trailingContent = {
            Box {
                IconButton(onClick = { menuOpen = true }) { IconMoreVert() }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(UiR.string.rename)) },
                        onClick = { menuOpen = false; onRename() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.saved_action_add_to_list)) },
                        onClick = { menuOpen = false; onAddToList() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(UiR.string.remove)) },
                        onClick = { menuOpen = false; onRemove() },
                    )
                }
            }
        },
    )
}
