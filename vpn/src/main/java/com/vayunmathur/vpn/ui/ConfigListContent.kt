package com.vayunmathur.vpn.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OverflowMenu
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.vpn.R
import com.vayunmathur.vpn.data.VpnConfig

/**
 * The tunnel list, with no ViewModel and no back stack so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 */
@Composable
fun ConfigListContent(
    configs: List<VpnConfig>,
    connectingId: Long?,
    activeId: Long?,
    selectedId: Long? = null,
    onImport: () -> Unit = {},
    onGeoPicker: () -> Unit = {},
    onToggleConnect: (VpnConfig) -> Unit = {},
    onOpen: (VpnConfig) -> Unit = {},
    onDelete: (VpnConfig) -> Unit = {},
    onBypassList: () -> Unit = {},
    onAlwaysOnVpn: () -> Unit = {},
) {
    val importDesc = stringResource(R.string.open_conf_file)
    LazyListScaffold(
        title = stringResource(R.string.app_name),
        actions = {
            OverflowMenu(icon = { IconMoreVert() }) {
                Item(
                    text = stringResource(R.string.bypass_list),
                    onClick = onBypassList,
                )
                Item(
                    text = stringResource(R.string.always_on_vpn),
                    onClick = onAlwaysOnVpn,
                )
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onImport,
                modifier = Modifier.semantics { contentDescription = importDesc },
            ) {
                IconAdd()
            }
        },
        horizontalPadding = 16.dp,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (configs.isEmpty()) {
            item {
                Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.widthIn(max = DesktopContentMaxWidth).padding(24.dp),
                    ) {
                        Text(
                            stringResource(R.string.no_tunnels_yet),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            stringResource(R.string.add_a_connection_by_opening_a_conf_file),
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = onImport,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.open_conf_file))
                        }
                    }
                }
            }
        } else {
            item {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Button(
                        onClick = onGeoPicker,
                        modifier = Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.browse_by_location))
                    }
                }
            }
            items(configs, key = { it.id }) { cfg ->
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    ConfigRow(
                        cfg = cfg,
                        isActive = activeId == cfg.id,
                        isConnecting = connectingId == cfg.id,
                        isSelected = selectedId == cfg.id,
                        onConnect = { onToggleConnect(cfg) },
                        onClick = { onOpen(cfg) },
                        onDelete = { onDelete(cfg) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfigRow(
    cfg: VpnConfig,
    isActive: Boolean,
    isConnecting: Boolean,
    isSelected: Boolean,
    onConnect: () -> Unit,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    val displayName = cfg.name.ifBlank { "Unnamed" }
    val openDetailsLabel = stringResource(R.string.open_tunnel_details)
    val actionDesc =
        if (isActive) {
            stringResource(R.string.disconnect_tunnel_a11y, displayName)
        } else {
            stringResource(R.string.connect_tunnel_a11y, displayName)
        }
    val deleteDesc = stringResource(R.string.delete_tunnel_a11y, displayName)
    val connectedA11y = stringResource(R.string.connected_status_a11y)
    val secondaryColor =
        when {
            isActive -> MaterialTheme.colorScheme.onPrimaryContainer
            isSelected -> MaterialTheme.colorScheme.onSecondaryContainer
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
    val cardColors =
        when {
            isActive -> CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            isSelected -> CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            else -> CardDefaults.cardColors()
        }
    Card(
        modifier =
            Modifier
                .widthIn(max = DesktopContentMaxWidth)
                .fillMaxWidth()
                .semantics { selected = isSelected }
                .clickable(onClickLabel = openDetailsLabel, onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = cardColors,
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        displayName,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.sharedText("vpn-title-${cfg.id}"),
                    )
                    if (cfg.provider.isNotBlank()) {
                        Text(
                            listOf(cfg.provider, cfg.city, cfg.countryCode)
                                .filter { it.isNotBlank() }
                                .joinToString(" — "),
                            fontSize = 12.sp,
                            color = secondaryColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (cfg.peerEndpoint.isNotBlank()) {
                        Text(
                            cfg.peerEndpoint,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = secondaryColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.sharedText("vpn-endpoint-${cfg.id}"),
                        )
                    }
                }
                if (isConnecting) {
                    Text(
                        stringResource(R.string.connecting_status),
                        fontSize = 12.sp,
                        color = secondaryColor,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onConnect,
                    modifier =
                        Modifier
                            .heightIn(min = 48.dp)
                            .semantics { contentDescription = actionDesc },
                ) {
                    Text(stringResource(if (isActive) R.string.disconnect else R.string.connect))
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.semantics { contentDescription = deleteDesc },
                ) {
                    IconDelete()
                }
            }
            if (isActive) {
                Text(
                    stringResource(R.string.connected_status),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier =
                        Modifier.semantics {
                            liveRegion = LiveRegionMode.Polite
                            contentDescription = connectedA11y
                        },
                )
            }
            if (cfg.address.isNotBlank()) {
                Text(
                    stringResource(R.string.address, cfg.address),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (cfg.peerAllowedIPs.isNotBlank()) {
                Text(
                    stringResource(R.string.allowed, cfg.peerAllowedIPs),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
