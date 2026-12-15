package com.vayunmathur.home.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.home.R
import com.vayunmathur.home.data.RememberedHub
import com.vayunmathur.home.domain.LocalNetworkAccess
import com.vayunmathur.home.network.DiscoveredHub
import com.vayunmathur.home.platform.ClientPhase
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconBluetooth
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text

/**
 * Phone start screen: hardware Matter hubs found on this Wi-Fi, the remembered
 * hub, and a Bluetooth provisioning entry point for setting up a new hub.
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
    onSetupNewHub: () -> Unit,
    onOpenAutomations: () -> Unit = {},
    requiresLocalNetworkGrant: Boolean = LocalNetworkAccess.requiresRuntimeGrant(Build.VERSION.SDK_INT),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val checkPermission = {
        !requiresLocalNetworkGrant ||
            ContextCompat.checkSelfPermission(context, LocalNetworkAccess.PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
    }
    var permissionGranted by remember { mutableStateOf(checkPermission()) }
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            permissionGranted = granted
            if (granted) onRetry()
        }
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    val nowGranted = checkPermission()
                    if (nowGranted && !permissionGranted) {
                        permissionGranted = true
                        onRetry()
                    } else {
                        permissionGranted = nowGranted
                    }
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        if (!permissionGranted) {
            permissionLauncher.launch(LocalNetworkAccess.PERMISSION)
        }
    }
    val retryWithPermissionCheck = {
        permissionGranted = checkPermission()
        onRetry()
    }
    val blocked = localNetworkBlocked || !permissionGranted
    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = phase == ClientPhase.SEARCHING || phase == ClientPhase.CONNECTING,
        onRefresh = retryWithPermissionCheck,
        actions = {
            OutlinedButton(onClick = onSetupNewHub) {
                IconBluetooth(modifier = Modifier.clearAndSetSemantics {})
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.picker_setup_hub),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (status.isNotBlank()) {
                    item(key = "status") {
                        Text(
                            status,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
                if (blocked) {
                    item(key = "blocked") {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    stringResource(R.string.picker_blocked_title),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    stringResource(R.string.picker_blocked_body),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (requiresLocalNetworkGrant) {
                                        Button(
                                            onClick = { permissionLauncher.launch(LocalNetworkAccess.PERMISSION) },
                                        ) { Text(stringResource(R.string.picker_blocked_allow)) }
                                    }
                                    OutlinedButton(onClick = retryWithPermissionCheck) {
                                        Text(stringResource(R.string.picker_retry))
                                    }
                                }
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
                                Text(
                                    stringResource(R.string.picker_none_body),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = retryWithPermissionCheck) {
                                        Text(stringResource(R.string.picker_retry))
                                    }
                                    OutlinedButton(onClick = onSetupNewHub) {
                                        Text(stringResource(R.string.picker_setup_hub))
                                    }
                                }
                            }
                        }
                    }
                }
                items(hubs, key = { it.hubId }) { hub ->
                    val compatible = hub.protocolVersion == HomeContract.PROTOCOL_VERSION
                    Card(
                        onClick = { onPick(hub) },
                        enabled = compatible,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        ListItem(
                            headlineContent = {
                                Text(hub.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent = {
                                Text(
                                    text =
                                        if (compatible) {
                                            "${hub.host}:${hub.port}"
                                        } else {
                                            stringResource(
                                                R.string.picker_incompatible,
                                                hub.protocolVersion,
                                                HomeContract.PROTOCOL_VERSION,
                                            )
                                        },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingContent = { IconHome(modifier = Modifier.clearAndSetSemantics {}) },
                            trailingContent = {
                                Button(
                                    onClick = { onPick(hub) },
                                    enabled = compatible,
                                ) { Text(stringResource(R.string.picker_connect)) }
                            },
                        )
                    }
                }
                item(key = "automations") {
                    Card(onClick = onOpenAutomations, modifier = Modifier.fillMaxWidth()) {
                        ListItem(
                            headlineContent = { Text(stringResource(R.string.auto_open)) },
                            supportingContent = { Text(stringResource(R.string.auto_privacy)) },
                            leadingContent = { IconHome(modifier = Modifier.clearAndSetSemantics {}) },
                            trailingContent = { IconChevronRight(modifier = Modifier.clearAndSetSemantics {}) },
                        )
                    }
                }
                if (lastHub != null && hubs.none { it.hubId == lastHub.hubId }) {
                    item(key = "last-hub-${lastHub.hubId}") {
                        val remembered =
                            DiscoveredHub(
                                hubId = lastHub.hubId,
                                name = lastHub.name,
                                host = lastHub.host,
                                port = lastHub.port,
                            )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                stringResource(R.string.picker_last_hub),
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.semantics { heading() },
                            )
                            Card(
                                onClick = { onPick(remembered) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                ListItem(
                                    headlineContent = {
                                        Text(lastHub.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    supportingContent = {
                                        Text(
                                            "${lastHub.host}:${lastHub.port}",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    leadingContent = { IconHome(modifier = Modifier.clearAndSetSemantics {}) },
                                    trailingContent = {
                                        Button(onClick = { onPick(remembered) }) {
                                            Text(stringResource(R.string.picker_connect))
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
