package com.vayunmathur.home.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.vayunmathur.home.R
import com.vayunmathur.home.data.RememberedHub
import com.vayunmathur.home.domain.LocalNetworkAccess
import com.vayunmathur.home.network.DiscoveredHub
import com.vayunmathur.home.platform.ClientPhase
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconTv
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * Phone start screen: hubs found on this Wi-Fi, plus the remembered hub.
 *
 * Open LAN join: tapping a hub connects with no pairing code. With no hub
 * found the screen says so and offers a fresh browse; it never invents a
 * hub or claims a connection that did not happen. When the platform has
 * refused local-network access (API 37+ without the runtime grant) the
 * screen says that instead, and offers the permission request: an empty
 * network and a blocked browse must not look the same.
 */
@Composable
fun HubPickerScreen(
    hubs: List<DiscoveredHub>,
    lastHub: RememberedHub?,
    phase: ClientPhase,
    status: String,
    localNetworkBlocked: Boolean,
    onPick: (DiscoveredHub) -> Unit,
    onRetry: () -> Unit,
) {
    val context = LocalContext.current
    var permissionGranted by remember {
        mutableStateOf(
            !LocalNetworkAccess.requiresRuntimeGrant(Build.VERSION.SDK_INT) ||
                ContextCompat.checkSelfPermission(context, LocalNetworkAccess.PERMISSION) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            permissionGranted = granted
            if (granted) onRetry()
        }
    // Discovery cannot work without the grant, so ask for it as this screen
    // appears (the screen exists only to discover); the blocked card below
    // re-offers the request when the answer was no.
    LaunchedEffect(Unit) {
        if (!permissionGranted) {
            permissionLauncher.launch(LocalNetworkAccess.PERMISSION)
        }
    }
    val blocked = localNetworkBlocked || !permissionGranted
    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = phase == ClientPhase.SEARCHING || phase == ClientPhase.CONNECTING,
        onRefresh = onRetry,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (status.isNotBlank()) {
                item(key = "status") { Text(status, color = MaterialTheme.colorScheme.error) }
            }
            item(key = "hint") {
                Text(
                    stringResource(R.string.picker_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (blocked) {
                item(key = "blocked") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(R.string.picker_blocked_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(stringResource(R.string.picker_blocked_body))
                        if (LocalNetworkAccess.requiresRuntimeGrant(Build.VERSION.SDK_INT)) {
                            Button(
                                onClick = { permissionLauncher.launch(LocalNetworkAccess.PERMISSION) },
                            ) { Text(stringResource(R.string.picker_blocked_allow)) }
                        }
                        Button(onClick = onRetry) { Text(stringResource(R.string.picker_retry)) }
                    }
                }
                }
            } else if (hubs.isEmpty()) {
                item(key = "empty") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(R.string.picker_none_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(stringResource(R.string.picker_none_body))
                        Button(onClick = onRetry) { Text(stringResource(R.string.picker_retry)) }
                    }
                }
                }
            }
            items(hubs, key = { it.hubId }) { hub ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        headlineContent = { Text(hub.name) },
                        supportingContent = { Text("${hub.host}:${hub.port}") },
                        leadingContent = { IconTv() },
                        trailingContent = {
                            Button(onClick = { onPick(hub) }) { Text(stringResource(R.string.picker_connect)) }
                        },
                    )
                }
            }
            if (lastHub != null && hubs.none { it.hubId == lastHub.hubId }) {
                item(key = "last-hub-${lastHub.hubId}") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.picker_last_hub, lastHub.name),
                    style = MaterialTheme.typography.titleSmall,
                )
                Card(modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        headlineContent = { Text(lastHub.name) },
                        supportingContent = { Text("${lastHub.host}:${lastHub.port}") },
                        leadingContent = { IconHome() },
                        trailingContent = {
                            Button(
                                onClick = {
                                    onPick(DiscoveredHub(lastHub.hubId, lastHub.name, lastHub.host, lastHub.port))
                                },
                            ) { Text(stringResource(R.string.picker_connect)) }
                        },
                    )
                }
                }
                }
            }
        }
    }
}
