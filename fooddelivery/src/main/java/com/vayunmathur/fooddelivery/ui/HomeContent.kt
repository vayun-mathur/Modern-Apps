package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.Merchant
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.paneContentMargin

/**
 * The nearby-restaurant list, with no API call or address lookup of its own so it can be
 * rendered from a `@Preview` — see `src/screenshotTest`, which is where the store listing
 * images come from.
 */
@Composable
fun HomeContent(
    merchants: List<Merchant>,
    loading: Boolean = false,
    noAddress: Boolean = false,
    onMerchantClick: (Int) -> Unit = {},
) {
    val margin = paneContentMargin()
    AppScaffold(topBar = {}, isRefreshing = loading) { padding ->
        if (loading) {
            // First load: content stays under the scaffold refresh indicator, no premature empty/no-address state.
            Box(Modifier.fillMaxSize().padding(padding))
        } else if (noAddress) {
            EmptyState(
                title = stringResource(R.string.set_your_address),
                message = stringResource(R.string.add_an_address_in_account_to_see_nearby),
                icon = { IconHome() },
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        } else if (merchants.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.no_restaurants_found),
                message = stringResource(R.string.check_your_connection_or_try_again_later),
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        } else {
            LazyVerticalGrid(
                columns = adaptiveGridCells(minCellSize = 300.dp),
                contentPadding = PaddingValues(horizontal = margin, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(padding),
            ) {
                // Deliberately unkeyed: /merchants/all/stores can return several store rows
                // per merchant and Merchant has no id-independent identity, so a key risks the
                // duplicate-key crash. It would buy nothing anyway — `merchants` is assigned
                // once and never replaced while the grid is on screen.
                items(merchants) { merchant ->
                    MerchantCard(merchant) { onMerchantClick(merchant.id) }
                }
            }
        }
    }
}
