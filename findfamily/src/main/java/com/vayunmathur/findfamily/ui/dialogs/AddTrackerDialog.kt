package com.vayunmathur.findfamily.ui.dialogs

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.Route
import com.vayunmathur.findfamily.platform.TrackerBinder
import com.vayunmathur.findfamily.platform.TrackerProvisioner
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Dev-only dialog to bind a new custom UWB tracker. Scans for trackers in pairing
 * mode ([TrackerProvisioner.unprovisioned]), lets the user name and pick one, then
 * runs the full bind ([TrackerBinder.bind]). Gated at the call site by
 * `BuildConfig.DEV_BUILD` (see the FAB menu in MainPage).
 */
@SuppressLint("MissingPermission")
@Composable
fun AddTrackerDialog(backStack: NavBackStack<Route>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var name by rememberSaveable { mutableStateOf("") }
    var binding by remember { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    var bindJob by remember { mutableStateOf<Job?>(null) }
    val devices = remember { mutableStateListOf<BluetoothDevice>() }

    // Cancel must always be reachable: while binding, the old code disabled
    // the Cancel button and blocked onDismissRequest, trapping the user
    // (TalkBack included) in the dialog until the BLE bind finished or
    // failed. Cancelling now cancels the in-flight bind and pops.
    val cancelAndPop = {
        bindJob?.cancel()
        bindJob = null
        backStack.pop()
    }

    LaunchedEffect(Unit) {
        try {
            TrackerProvisioner(context).unprovisioned().collect { d ->
                if (devices.none { it.address == d.address }) devices.add(d)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            Log.status("AddTrackerDialog", "tracker scan denied", e)
        } catch (e: IllegalStateException) {
            Log.status("AddTrackerDialog", "tracker scan unavailable", e)
        }
    }

    Dialog({ cancelAndPop() }) {
        AddTrackerContent(
            name = name,
            deviceLabels = devices.map { d -> (runCatching { d.name }.getOrNull() ?: d.address) to d.address },
            binding = binding,
            failed = failed,
            onNameChange = { name = it },
            onDeviceClick = { index ->
                val trimmedName = name.trim()
                if (trimmedName.isEmpty()) return@AddTrackerContent
                val device = devices.getOrNull(index) ?: return@AddTrackerContent
                failed = false
                binding = true
                bindJob = scope.launch {
                    val ok = TrackerBinder.bind(context, trimmedName, device)
                    binding = false
                    if (ok) backStack.pop() else failed = true
                }
            },
            onCancel = { cancelAndPop() },
        )
    }
}

/** Stateless add-tracker content: the route entry supplies scanned device labels and callbacks. */
@Composable
internal fun AddTrackerContent(
    name: String,
    deviceLabels: List<Pair<String, String>>,
    binding: Boolean,
    failed: Boolean,
    onNameChange: (String) -> Unit,
    onDeviceClick: (Int) -> Unit,
    onCancel: () -> Unit,
) {
    Card {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.add_tracker_title), style = MaterialTheme.typography.headlineMedium)

            OutlinedTextField(
                name, onNameChange,
                label = { Text(stringResource(R.string.add_tracker_name_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )

            Text(
                stringResource(R.string.add_tracker_scan_hint),
                style = MaterialTheme.typography.bodySmall,
            )

            if (deviceLabels.isEmpty()) {
                Text(stringResource(R.string.add_tracker_scanning), style = MaterialTheme.typography.bodyMedium)
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(deviceLabels.indices.toList(), key = { deviceLabels[it].second }) { index ->
                        val (label, address) = deviceLabels[index]
                        Card(Modifier.clickable(enabled = !binding && name.isNotBlank()) {
                            onDeviceClick(index)
                        }) {
                            ListItem(
                                { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                colors = ListItemDefaults.colors(),
                                supportingContent = { Text(address, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                    }
                }
            }

            if (binding) {
                Text(stringResource(R.string.add_tracker_binding), style = MaterialTheme.typography.bodyMedium)
            }
            if (failed) {
                Text(
                    stringResource(R.string.add_tracker_failed),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            Button(onCancel) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    }

}
