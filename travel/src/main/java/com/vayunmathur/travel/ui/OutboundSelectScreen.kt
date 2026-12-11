package com.vayunmathur.travel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.travel.R
import com.vayunmathur.travel.domain.groupInboundSlices
import com.vayunmathur.travel.domain.groupOutboundSlices
import com.vayunmathur.travel.domain.sliceSignature
import com.vayunmathur.travel.platform.OutboundSelectActions
import com.vayunmathur.travel.platform.PartialFlowState

/**
 * Stateless round-trip step 1: each outbound flight as a card that expands
 * into the return flights it pairs with. Rendered from literals by previews.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OutboundSelectScreen(state: PartialFlowState, actions: OutboundSelectActions) {
    val outbounds = remember(state.allOffers) {
        groupOutboundSlices(state.allOffers).map { out ->
            out to groupInboundSlices(state.allOffers, sliceSignature(out.slices[0]))
        }
    }
    var expanded by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    PartialScaffold(
        title = stringResource(R.string.choose_flights),
        subtitle = stringResource(R.string.step_1_of_2),
        onBack = { actions.back() },
        state = state,
        isEmpty = outbounds.isEmpty(),
        horizontalPadding = 16.dp,
    ) {
        outbounds.forEach { (outbound, returns) ->
            val signature = sliceSignature(outbound.slices[0])
            item(key = signature) {
                OutboundFlightCard(
                    outbound = outbound,
                    returns = returns,
                    expanded = signature in expanded,
                    onToggle = {
                        expanded = if (signature in expanded) expanded - signature else expanded + signature
                    },
                    onPickReturn = { offer -> actions.pickReturn(offer, signature) },
                )
            }
        }
    }
}
