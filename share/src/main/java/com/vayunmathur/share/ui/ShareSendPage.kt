package com.vayunmathur.share.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.share.R
import com.vayunmathur.share.network.transport.Connection
import com.vayunmathur.share.platform.ShareViewModel

/**
 * The whole in-app surface: sending.
 *
 * Receiving has no screen. It is driven by notifications and turned on and off from a Quick
 * Settings tile, so it works when the app has never been opened.
 */
@Composable
fun ShareSendPage(viewModel: ShareViewModel) {
    val isScanning by viewModel.isScanning.collectAsState()
    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = isScanning,
        onRefresh = viewModel::startScan,
    ) { padding ->
        // Letterboxed on expanded windows so the cards keep a readable measure.
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            ShareSendScreen(
                viewModel = viewModel,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * Collects a live [Connection]'s flows and hands them to [TransferCard].
 *
 * Split so the rendering half is drivable from literal data: a `Connection` owns a TCP socket
 * and a native session handle, and Layoutlib can load neither.
 */
@Composable
internal fun TransferCardHost(conn: Connection, onDisconnect: () -> Unit) {
    val state by conn.state.collectAsState()
    val error by conn.error.collectAsState()
    val sent by conn.bytesSent.collectAsState()
    val peerName by conn.peerName.collectAsState()
    TransferCard(
        endpoint = peerName ?: conn.remoteEndpoint,
        state = state,
        bytesSent = sent,
        error = error,
        onDisconnect = onDisconnect,
    )
}
