package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.vayunmathur.home.R
import com.vayunmathur.home.data.RememberedHub
import com.vayunmathur.home.network.DiscoveredHub
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvGrid
import com.vayunmathur.library.tv.TvInfoCard
import com.vayunmathur.library.tv.TvInitialFocus
import com.vayunmathur.library.tv.tvFullWidth
import com.vayunmathur.library.tv.tvGridHeader
import com.vayunmathur.library.ui.IconHome

/** TV start screen: D-pad picker for hardware Matter hubs on this Wi-Fi. */
@Composable
fun TvHubPickerScreen(
    hubs: List<DiscoveredHub>,
    lastHub: RememberedHub?,
    status: String,
    localNetworkBlocked: Boolean,
    onPick: (DiscoveredHub) -> Unit,
    onRetry: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val allEntries =
        buildList {
            addAll(hubs)
            if (lastHub != null && hubs.none { it.hubId == lastHub.hubId }) {
                add(DiscoveredHub(lastHub.hubId, lastHub.name, lastHub.host, lastHub.port))
            }
        }
    TvInitialFocus(focusRequester, key = allEntries.size)
    val title = stringResource(R.string.tv_hubs_title)
    val noneText = stringResource(R.string.tv_hubs_none)
    val blockedText = stringResource(R.string.picker_blocked_body)
    val retryLabel = stringResource(R.string.picker_retry)
    TvGrid(columns = 3) {
        tvGridHeader(key = "hubs-header", title = title, first = true)
        if (status.isNotBlank()) {
            tvFullWidth(key = "status") {
                Text(text = status, modifier = Modifier.padding(bottom = 8.dp))
            }
        }
        if (localNetworkBlocked) {
            tvFullWidth(key = "blocked") { Text(blockedText) }
        } else if (allEntries.isEmpty()) {
            tvFullWidth(key = "empty") { Text(noneText) }
        }
        allEntries.forEachIndexed { index, hub ->
            val compatible = hub.protocolVersion == HomeContract.PROTOCOL_VERSION
            item(key = hub.hubId) {
                TvInfoCard(
                    title = hub.name,
                    subtitle =
                        if (compatible) {
                            "${hub.host}:${hub.port}"
                        } else {
                            stringResource(
                                R.string.picker_incompatible,
                                hub.protocolVersion,
                                HomeContract.PROTOCOL_VERSION,
                            )
                        },
                    onClick = { onPick(hub) },
                    leading = { IconHome() },
                    modifier = if (index == 0) Modifier.focusRequester(focusRequester) else Modifier,
                )
            }
        }
        tvFullWidth(key = "retry") {
            TvButton(
                text = retryLabel,
                onClick = onRetry,
                modifier = if (allEntries.isEmpty()) Modifier.focusRequester(focusRequester) else Modifier,
            )
        }
    }
}
