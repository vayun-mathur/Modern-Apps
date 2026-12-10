package com.vayunmathur.vpn.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.vpn.R
import com.vayunmathur.vpn.Route
import com.vayunmathur.vpn.data.VpnConfig
import com.vayunmathur.vpn.data.WgConfigParser
import com.vayunmathur.vpn.platform.VpnViewModel

/**
 * Read-only detail for an imported .conf tunnel — the only way to add is opening a .conf file.
 * Export as wg-quick .conf is supported.
 */
@Composable
fun ConfigDetailPage(backStack: NavBackStack<Route>, vm: VpnViewModel, id: Long) {
    val cfg = vm.configState(id)
    ConfigDetailContent(cfg = cfg, onNavigateBack = { backStack.pop() })
}

/**
 * The tunnel detail itself, stateless apart from the exported-text reveal
 * (in-screen sub-state): the config is passed in, so the detail renders
 * identically from the ViewModel (in [ConfigDetailPage]) or from literal
 * fixtures (the `src/screenshotTest` capture for `Route.Detail`).
 */
@Composable
internal fun ConfigDetailContent(cfg: VpnConfig, onNavigateBack: () -> Unit) {
    var exportText by remember(cfg.id) { mutableStateOf<String?>(null) }
    val id = cfg.id
    val displayName = cfg.name.ifBlank { "Unnamed" }

    DetailScaffold(
        title = stringResource(R.string.tunnel, displayName),
        onNavigateBack = onNavigateBack,
    ) {
        Text(
            stringResource(R.string.name, displayName),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.sharedText("vpn-title-$id"),
        )
        if (cfg.peerEndpoint.isNotBlank()) {
            Text(
                stringResource(R.string.endpoint, cfg.peerEndpoint),
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.sharedText("vpn-endpoint-$id"),
            )
        }
        if (cfg.address.isNotBlank()) {
            Text(stringResource(R.string.address, cfg.address), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
        if (cfg.dns.isNotBlank()) {
            Text(stringResource(R.string.dns, cfg.dns), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
        if (cfg.peerAllowedIPs.isNotBlank()) {
            Text(
                stringResource(R.string.allowedips, cfg.peerAllowedIPs),
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
        Text(stringResource(R.string.mtu_keepalive_s, cfg.mtu, cfg.peerKeepalive), fontSize = 12.sp)
        if (cfg.privateKey.isNotBlank()) {
            Text(
                stringResource(R.string.privatekey, cfg.privateKey.take(16)),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (cfg.publicKey.isNotBlank()) {
            Text(stringResource(R.string.publickey, cfg.publicKey), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        if (cfg.peerPublicKey.isNotBlank()) {
            Text(
                stringResource(R.string.peer_publickey, cfg.peerPublicKey),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
        }

        Button({ exportText = WgConfigParser.toWgQuick(cfg) }, Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.export_as_conf))
        }

        exportText?.let { exported ->
            SelectionContainer {
                Text(exported, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.fillMaxWidth())
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
