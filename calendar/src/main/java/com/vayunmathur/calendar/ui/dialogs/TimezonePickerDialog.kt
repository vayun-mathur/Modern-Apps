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
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.calendar.R
import com.vayunmathur.library.util.LocalNavResultRegistry
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toJavaZoneOffset
import kotlin.time.Clock

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimezonePickerDialog(backStack: NavBackStack<com.vayunmathur.calendar.Route>, resultKey: String) {
    val registry = LocalNavResultRegistry.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }

    // Build a list of pairs (zoneId, offsetString) once so we can search offsets too
    val zoneWithOffset = remember {
        TimeZone.availableZoneIds.toList().sorted().map { z ->
            val zid = TimeZone.of(z)
            // compute current offset for this zone
            val offset = zid.offsetAt(Clock.System.now())
            val offsetId = if (offset.toJavaZoneOffset().id == "Z") "+00:00" else offset.toJavaZoneOffset().id
            val offsetStr = "UTC${offsetId}"
            z to offsetStr
        }
    }

    val zones = if (query.isBlank()) zoneWithOffset
    else zoneWithOffset.filter { (z, off) -> z.contains(query, ignoreCase = true) || off.contains(query, ignoreCase = true) }

    AlertDialog(
        onDismissRequest = { backStack.pop() },
        title = { Text(stringResource(R.string.choose_timezone)) },
        text = {
            Column {
                // Search field
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    label = { Text(stringResource(UiR.string.search)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                )

                if (zones.isEmpty()) {
                    Text(stringResource(R.string.no_results), modifier = Modifier.padding(12.dp))
                } else {
                    // Scrollable list of zones with offsets
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(zones, key = { (z, _) -> z }) { (z, off) ->
                            Row(modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    scope.launch { registry.dispatchResult(resultKey, z) }
                                    backStack.pop()
                                }
                                .padding(12.dp)) {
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
            Button(onClick = { backStack.pop() }) { Text(stringResource(UiR.string.close)) }
        }
    )
}
