package com.vayunmathur.clock.ui.dialogs

// SCAFFOLD SEARCH EXCEPTION: dialog-local city filter inside a DialogPage with no scaffold host
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.vayunmathur.clock.R
import com.vayunmathur.clock.Route
import com.vayunmathur.clock.platform.ClockViewModel
import com.vayunmathur.clock.platform.WorldClockCities
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "SelectTimeZonesDialog"

@Composable
fun SelectTimeZonesDialog(
    backStack: NavBackStack<Route>,
    ds: DataStoreUtils,
    clockViewModel: ClockViewModel,
) {
    val context = LocalContext.current
    LaunchedEffect(clockViewModel) { clockViewModel.ensureCitiesLoaded() }
    val selectedCities by WorldClockCities.flow(ds).collectAsState(initial = null)
    val cities by clockViewModel.cities.collectAsState()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    // Map all available IDs to a pair of (Clean City Name, Original ID)
    val allOptions =
        remember(cities) {
            cities?.entries?.map { Triple(it.key, it.value, "${it.key} ${it.value}".lowercase()) }
        } ?: listOf()

    // Keyed on the arrival of the stored selection rather than on the selection itself, so the
    // pinned block is recomputed per search but a row never jumps out from under a tapping finger.
    val selectionLoaded = selectedCities != null
    val filteredOptions by produceState(
        initialValue = emptyList(),
        allOptions,
        searchQuery,
        selectionLoaded,
    ) {
        if (!selectionLoaded) return@produceState
        val selected = selectedCities.orEmpty().toSet()
        val query = searchQuery.trim().lowercase()
        value =
            withContext(Dispatchers.Default) {
                val matches =
                    if (query.isEmpty()) {
                        allOptions
                    } else {
                        allOptions.filter { (_, _, searchable) ->
                            searchable.contains(query)
                        }
                    }
                val (pinned, rest) = matches.partition { (city, _, _) -> city in selected }
                pinned + rest
            }
    }
    SelectTimeZonesDialogContent(
        options = filteredOptions.map { (city, id, _) -> city to id },
        selectedCities = selectedCities.orEmpty().toSet(),
        searchQuery = searchQuery,
        onSearchChange = { searchQuery = it },
        onToggle = { city ->
            scope.launch {
                @Suppress("TooGenericExceptionCaught")
                try {
                    WorldClockCities.toggle(ds, city)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.error(TAG, "Failed to toggle world clock city", e)
                    AppMessages.show(context.getString(R.string.error_save_failed))
                }
            }
        },
        onDismiss = { backStack.pop() },
    )
}

/**
 * The city-picker dialog itself, stateless: the already-filtered [options]
 * (city name to time-zone ID, selected cities pinned first by the caller),
 * the [selectedCities] set and the search query are passed in, and toggles are
 * reported through a callback, so the dialog renders identically from the
 * ViewModel/DataStore (in [SelectTimeZonesDialog]) or from literal fixtures
 * (the `src/screenshotTest` capture for `Route.SelectTimeZonesDialog`).
 * Loading the city map, filtering it off the main thread and persisting
 * toggles stay in [SelectTimeZonesDialog]; this composable only lays out rows.
 */
@Composable
internal fun SelectTimeZonesDialogContent(
    options: List<Pair<String, String>>,
    selectedCities: Set<String>,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onToggle: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismiss) {
        SelectTimeZonesDialogCard(
            options = options,
            selectedCities = selectedCities,
            searchQuery = searchQuery,
            onSearchChange = onSearchChange,
            onToggle = onToggle,
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun SelectTimeZonesDialogCard(
    options: List<Pair<String, String>>,
    selectedCities: Set<String>,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onToggle: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val clearSearchDesc = stringResource(R.string.cd_clear_search)
    Card(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.8f),
            // Limit height so it doesn't take the whole screen
        ) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    stringResource(R.string.select_cities_title),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(8.dp))

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    label = { Text(stringResource(R.string.search)) },
                    trailingIcon =
                        if (searchQuery.isNotEmpty()) {
                            {
                                IconButton(
                                    onClick = { onSearchChange("") },
                                    modifier = Modifier.semantics { contentDescription = clearSearchDesc },
                                ) {
                                    IconClose()
                                }
                            }
                        } else {
                            null
                        },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(8.dp))

                LazyColumn(Modifier.weight(1f)) {
                    if (options.isEmpty() && searchQuery.isNotBlank()) {
                        item {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    stringResource(R.string.no_matching_cities),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    } else {
                        items(options, key = { (city, _) -> city }) { (city, id) ->
                            val isSelected = city in selectedCities
                            ListItem(
                                content = {
                                    Text(
                                        city,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                supportingContent = {
                                    Text(
                                        id,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                trailingContent = {
                                    Checkbox(checked = isSelected, onCheckedChange = null)
                                },
                                modifier =
                                    Modifier.toggleable(
                                        value = isSelected,
                                        role = Role.Checkbox,
                                        onValueChange = { onToggle(city) },
                                    ),
                                colors = ListItemDefaults.colors(Color.Transparent),
                            )
                        }
                    }
                }

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text(stringResource(R.string.done))
                }
            }
        }
}
