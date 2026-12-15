package com.vayunmathur.calendar.ui.dialogs

// SCAFFOLD SEARCH EXCEPTION: dialog-local timezone filter inside a picker dialog; no scaffold host
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.Route
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toJavaZoneOffset
import kotlin.time.Clock

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimezonePickerDialog(backStack: NavBackStack<Route>, resultKey: String) {
    val registry = LocalNavResultRegistry.current
    val scope = rememberCoroutineScope()

    // Build (zoneId, offsetString) pairs off the main thread so searching ~600 zones never stutters.
    val zoneWithOffset by produceState<List<Pair<String, String>>>(emptyList()) {
        value = withContext(Dispatchers.Default) {
            val now = Clock.System.now()
            TimeZone.availableZoneIds.toList().sorted().map { z ->
                val zid = TimeZone.of(z)
                val offset = zid.offsetAt(now)
                val offsetId = if (offset.toJavaZoneOffset().id == "Z") "+00:00" else offset.toJavaZoneOffset().id
                z to "UTC$offsetId"
            }
        }
    }

    TimezonePickerDialogContent(
        zoneWithOffset = zoneWithOffset,
        onSelect = { z ->
            scope.launch { registry.dispatchResult(resultKey, z) }
            backStack.pop()
        },
        onDismiss = { backStack.pop() },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimezonePickerDialogContent(
    zoneWithOffset: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    initialQuery: String = "",
) {
    var query by rememberSaveable { mutableStateOf(initialQuery) }

    val zones = if (query.isBlank()) {
        zoneWithOffset
    } else {
        zoneWithOffset.filter { (z, off) ->
            z.contains(query, ignoreCase = true) || off.contains(query, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.choose_timezone)) },
        text = {
            Column {
                // Search field
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    label = { Text(stringResource(R.string.search)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                )

                if (zoneWithOffset.isNotEmpty() && zones.isEmpty()) {
                    Text(stringResource(R.string.no_results), modifier = Modifier.padding(12.dp))
                } else {
                    // Scrollable list of zones with offsets
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(zones, key = { (z, _) -> z }) { (z, off) ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable { onSelect(z) }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.fillMaxWidth().padding(end = 8.dp)) {
                                    Text(text = z, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(text = "($off)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}
