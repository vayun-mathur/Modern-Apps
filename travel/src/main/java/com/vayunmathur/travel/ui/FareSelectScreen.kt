package com.vayunmathur.travel.ui

import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.travel.R
import com.vayunmathur.travel.platform.FareSelectActions
import com.vayunmathur.travel.platform.PartialFlowState

/**
 * Stateless round-trip step 2: pick the fare for the chosen outbound +
 * return, then review. Rendered from literals by previews.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FareSelectScreen(state: PartialFlowState, actions: FareSelectActions) {
    PartialScaffold(
        title = stringResource(R.string.choose_fare),
        subtitle = stringResource(R.string.step_2_of_2),
        onBack = { actions.back() },
        state = state,
        isEmpty = state.offers.isEmpty(),
    ) {
        items(state.offers) { offer ->
            FareCard(offer) { actions.selectFare(offer) }
        }
    }
}
