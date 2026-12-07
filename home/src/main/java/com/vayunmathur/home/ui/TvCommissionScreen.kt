package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.vayunmathur.home.R
import com.vayunmathur.home.domain.CommissioningState
import com.vayunmathur.home.domain.HubState
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvInitialFocus

/**
 * TV commissioning detail for one discovered Matter node.
 *
 * Shows what discovery actually knows about the node (vendor/product,
 * lifecycle) and the hub-side commissioning state. The setup code itself
 * is entered on the phone (Route.Commission); the TV action retries the
 * attempt, which asks for a code honestly when none was supplied. The
 * outcome text comes from the hub's controller callbacks, so a failed
 * pairing says so here instead of claiming the device joined.
 */
@Composable
fun TvCommissionScreen(
    state: HubState,
    nodeId: Long,
    matterDetail: String,
    onNavigateBack: () -> Unit,
    onCommission: (Long) -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    TvInitialFocus(focusRequester)
    val device = state.devices.firstOrNull { it.nodeId == nodeId }
    Column(
        modifier = Modifier.padding(horizontal = 48.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = device?.name ?: stringResource(R.string.device_title),
            style = MaterialTheme.typography.headlineMedium,
        )
        if (device == null) {
            Text(stringResource(R.string.device_missing))
        } else {
            Text(matterStateText(device.commissioningState))
            if (device.vendorId != null && device.productId != null) {
                Text(
                    stringResource(R.string.matter_vendor_product, device.vendorId, device.productId),
                )
            }
            if (matterDetail.isNotBlank()) {
                Text(matterDetail)
            }
            val canCommission =
                device.commissioningState == CommissioningState.DISCOVERED ||
                    device.commissioningState == CommissioningState.FAILED
            TvButton(
                text = stringResource(R.string.matter_commission),
                onClick = { onCommission(nodeId) },
                enabled = canCommission,
                modifier = Modifier.focusRequester(focusRequester),
            )
        }
        TvButton(text = stringResource(R.string.tv_back), onClick = onNavigateBack)
    }
}

@Composable
internal fun matterStateText(state: CommissioningState): String =
    stringResource(
        when (state) {
            CommissioningState.DISCOVERED -> R.string.matter_state_discovered
            CommissioningState.COMMISSIONING -> R.string.matter_state_commissioning
            CommissioningState.OPERATIONAL -> R.string.matter_state_operational
            CommissioningState.FAILED -> R.string.matter_state_failed
        },
    )
