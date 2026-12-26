package com.vayunmathur.auto.ui

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.auto.R
import com.vayunmathur.auto.network.UsbConnector
import com.vayunmathur.auto.network.WifiDirectConnector
import com.vayunmathur.auto.platform.PairingViewModel
import com.vayunmathur.auto.protocol.TransportKind
import com.vayunmathur.auto.protocol.UsbSessionState
import com.vayunmathur.auto.protocol.WirelessSessionState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.appBarScrollBehavior
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.ui.rememberMultiplePermissionRequest

/** How the phone attaches to a car: USB cable, wireless, and what the install allows. */
@Composable
fun PairingScreen(
    viewModel: PairingViewModel,
    onNavigateBack: () -> Unit,
) {
    val context = LocalContext.current
    val usbState by viewModel.usbState.collectAsStateWithLifecycle()
    val usbLabel by viewModel.usbLabel.collectAsStateWithLifecycle()
    val wirelessState by viewModel.wirelessState.collectAsStateWithLifecycle()
    val roleHeld by viewModel.roleHeld.collectAsStateWithLifecycle()
    val selected by viewModel.selected.collectAsStateWithLifecycle()

    DisposableEffect(context) {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context,
                    intent: Intent,
                ) {
                    when (intent.action) {
                        WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION ->
                            WifiDirectConnector.onConnectionChanged(intent)
                        WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION ->
                            WifiDirectConnector.onPeersChanged()
                    }
                }
            }
        val filter =
            IntentFilter().apply {
                addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            }
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    val messenger = rememberMessenger()
    val permissionDeniedMessage = stringResource(R.string.pairing_wireless_permission_denied)
    val requestNearby =
        rememberMultiplePermissionRequest(
            permissions =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.NEARBY_WIFI_DEVICES)
                } else {
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
                },
            onResult = { granted ->
                if (granted) WifiDirectConnector.start(context) else messenger.show(permissionDeniedMessage)
            },
        )
    PairingScreen(
        usbState = usbState,
        usbLabel = usbLabel,
        wirelessState = wirelessState,
        roleHeld = roleHeld,
        selected = selected,
        onNavigateBack = onNavigateBack,
        onUsbRetry = remember(context) { { UsbConnector.retryPermission(context) } },
        onWirelessSearch = requestNearby,
        onWirelessCancel = remember { { WifiDirectConnector.cancel() } },
    )
}

/**
 * Stateless pairing screen: USB + wireless rows, transport and role rows.
 * Uses a two-column card grid on expanded screens and [DesktopMaxWidthContainer]
 * on medium screens while keeping compact phones single-column.
 */
@Composable
fun PairingScreen(
    usbState: UsbSessionState,
    usbLabel: String?,
    wirelessState: WirelessSessionState,
    roleHeld: Boolean,
    selected: TransportKind?,
    onNavigateBack: () -> Unit,
    onUsbRetry: () -> Unit,
    onWirelessSearch: () -> Unit,
    onWirelessCancel: () -> Unit,
) {
    val scrollBehavior = appBarScrollBehavior()
    val expanded = isExpandedWidth()
    AppScaffold(
        title = stringResource(R.string.pairing_title),
        onNavigateBack = onNavigateBack,
        scrollBehavior = scrollBehavior,
    ) { padding ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            maxWidth = if (expanded) EXPANDED_PAIRING_MAX_WIDTH else 720.dp,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                PairingCardPair(
                    expanded = expanded,
                    first = { mod -> UsbRow(usbState, usbLabel, onUsbRetry, mod) },
                    second = { mod -> WirelessRow(wirelessState, onWirelessSearch, onWirelessCancel, mod) },
                )
                PairingCardPair(
                    expanded = expanded,
                    first = { mod -> TransportRow(selected, mod) },
                    second = { mod -> RoleRow(roleHeld, mod) },
                )
            }
        }
    }
}

@Composable
private fun PairingCardPair(
    expanded: Boolean,
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
) {
    if (expanded) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            first(Modifier.weight(1f))
            second(Modifier.weight(1f))
        }
    } else {
        first(Modifier.fillMaxWidth())
        second(Modifier.fillMaxWidth())
    }
}

@Composable
private fun PairingStatusCard(
    title: String,
    status: String,
    liveStatus: Boolean,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Card(modifier.fillMaxWidth()) {
        Column {
            ListItem(
                headlineContent = {
                    Text(
                        title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                },
                supportingContent = {
                    Text(
                        status,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier =
                            if (liveStatus) {
                                Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                            } else {
                                Modifier
                            },
                    )
                },
            )
            action?.invoke()
        }
    }
}

@Composable
private fun UsbRow(
    state: UsbSessionState,
    label: String?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val line =
        when (state) {
            UsbSessionState.DETACHED -> stringResource(R.string.pairing_usb_detached)
            UsbSessionState.AWAITING_PERMISSION -> stringResource(R.string.pairing_usb_permission, label ?: "")
            UsbSessionState.PERMISSION_DENIED -> stringResource(R.string.pairing_usb_denied)
            UsbSessionState.CONNECTED -> stringResource(R.string.pairing_usb_connected, label ?: "")
            UsbSessionState.DISCONNECTED -> stringResource(R.string.pairing_usb_lost)
        }
    PairingStatusCard(
        title = stringResource(R.string.pairing_usb),
        status = line.trim(),
        liveStatus = true,
        modifier = modifier,
        action =
            if (state == UsbSessionState.PERMISSION_DENIED) {
                {
                    OutlinedButton(
                        onClick = onRetry,
                        modifier =
                            Modifier
                                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                                .defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.pairing_usb_retry))
                    }
                }
            } else {
                null
            },
    )
}

@Composable
private fun WirelessRow(
    state: WirelessSessionState,
    onSearch: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val line =
        when (state) {
            WirelessSessionState.IDLE -> stringResource(R.string.pairing_wireless_idle)
            WirelessSessionState.NEGOTIATING_WIFI -> stringResource(R.string.pairing_wireless_searching)
            WirelessSessionState.WIFI_READY -> stringResource(R.string.pairing_wireless_ready)
            WirelessSessionState.CONNECTED -> stringResource(R.string.pairing_wireless_connected)
            WirelessSessionState.DISCONNECTED -> stringResource(R.string.pairing_wireless_lost)
        }
    val buttonMod = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp).defaultMinSize(minHeight = 48.dp)
    PairingStatusCard(
        title = stringResource(R.string.pairing_transport_wireless),
        status = line,
        liveStatus = true,
        modifier = modifier,
        action =
            when (state) {
                WirelessSessionState.IDLE, WirelessSessionState.DISCONNECTED -> {
                    {
                        Button(onClick = onSearch, modifier = buttonMod) {
                            Text(stringResource(R.string.pairing_wireless_search))
                        }
                    }
                }
                WirelessSessionState.NEGOTIATING_WIFI, WirelessSessionState.WIFI_READY -> {
                    {
                        OutlinedButton(onClick = onCancel, modifier = buttonMod) {
                            Text(stringResource(R.string.pairing_wireless_cancel))
                        }
                    }
                }
                WirelessSessionState.CONNECTED -> null
            },
    )
}

@Composable
private fun TransportRow(
    selected: TransportKind?,
    modifier: Modifier = Modifier,
) {
    val line =
        when (selected) {
            TransportKind.USB -> stringResource(R.string.pairing_transport_usb)
            TransportKind.WIRELESS -> stringResource(R.string.pairing_transport_wireless)
            TransportKind.TCP_LOOPBACK -> stringResource(R.string.pairing_transport_loopback)
            null -> stringResource(R.string.pairing_transport_none)
        }
    PairingStatusCard(
        title = stringResource(R.string.pairing_transport),
        status = line,
        liveStatus = true,
        modifier = modifier,
    )
}

@Composable
private fun RoleRow(
    held: Boolean,
    modifier: Modifier = Modifier,
) {
    PairingStatusCard(
        title = stringResource(R.string.pairing_role),
        status = stringResource(if (held) R.string.pairing_role_held else R.string.pairing_role_missing),
        liveStatus = false,
        modifier = modifier,
    )
}

private val EXPANDED_PAIRING_MAX_WIDTH = 960.dp
