package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.domain.PassFilter

private val PASS_TAB_FILTERS =
    listOf(
        PassFilter.ALL,
        PassFilter.BOARDING_PASS,
        PassFilter.EVENT_TICKET,
        PassFilter.TRANSIT,
        PassFilter.COUPON,
        PassFilter.EXPIRED,
    )

/** Horizontally scrollable category filter chips plus a "Hide expired" toggle chip on the Passes tab. */
@Composable
fun PassFilterBar(
    activeFilter: PassFilter,
    hideExpired: Boolean,
    horizontalPadding: Dp,
    onFilterChange: (PassFilter) -> Unit,
    onHideExpiredChange: (Boolean) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(PASS_TAB_FILTERS, key = { it.name }) { filter ->
            val selected = filter == activeFilter
            FilterChip(
                selected = selected,
                onClick = { onFilterChange(filter) },
                leadingIcon = if (selected) ({ IconCheck() }) else null,
                label = { Text(filterLabel(filter)) },
            )
        }
        item(key = "hide-expired") {
            FilterChip(
                selected = hideExpired,
                onClick = { onHideExpiredChange(!hideExpired) },
                leadingIcon = if (hideExpired) ({ IconCheck() }) else null,
                label = { Text(stringResource(R.string.filter_hide_expired)) },
            )
        }
    }
}

@Composable
private fun filterLabel(filter: PassFilter): String =
    when (filter) {
        PassFilter.ALL -> stringResource(R.string.filter_all)
        PassFilter.BOARDING_PASS -> stringResource(R.string.pass_kind_boarding)
        PassFilter.EVENT_TICKET -> stringResource(R.string.filter_tickets)
        PassFilter.TRANSIT -> stringResource(R.string.filter_transit)
        PassFilter.STORE_CARD -> stringResource(R.string.filter_loyalty)
        PassFilter.COUPON -> stringResource(R.string.pass_kind_coupon)
        PassFilter.EXPIRED -> stringResource(R.string.pass_expired)
    }
