package com.vayunmathur.office.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.OfflineBanner
import com.vayunmathur.library.util.rememberIsOnline
import com.vayunmathur.office.R
import com.vayunmathur.office.Route
import com.vayunmathur.office.platform.OfficeDocMeta
import com.vayunmathur.office.platform.OfficeViewModel
import com.vayunmathur.office.platform.enableOnlineSharing
import com.vayunmathur.office.platform.refreshOnline

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlineTab(viewModel: OfficeViewModel, onOpenDoc: (OfficeDocMeta) -> Unit, backStack: NavBackStack<Route>? = null) {
    val onlineEnabled by viewModel.onlineEnabled.collectAsState()
    if (!onlineEnabled) {
        OnlineDisabledScreen(onEnable = { viewModel.enableOnlineSharing() })
        return
    }
    OnlineInit(viewModel)
    val docs by viewModel.onlineDocs.collectAsState()
    val requests by viewModel.pendingRequests.collectAsState()
    val deviceId = viewModel.syncDeviceId
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val online by rememberIsOnline()
    val context = LocalContext.current
    AppScaffold(
        title = stringResource(R.string.online),
        actions = {
            IconButton(onClick = { viewModel.refreshOnline() }) {
                IconRefresh()
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            OfflineBanner(online)
            DesktopMaxWidthContainer {
                Column(Modifier.fillMaxSize().padding(horizontal = SpacingContent)) {
                    OnlineDeviceHeader(deviceId, scope, clipboard)
                    Spacer(Modifier.height(SpacingSm))
                    OnlineDocLists(viewModel, docs, requests, context, onOpenDoc, backStack)
                }
            }
        }
    }
}
