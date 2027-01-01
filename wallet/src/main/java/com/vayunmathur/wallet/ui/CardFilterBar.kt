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
import com.vayunmathur.wallet.domain.CardFilter

/** Filter chips inside the Cards tab: All, Loyalty, Gift cards, Memberships. */
@Composable
fun CardFilterBar(
    activeFilter: CardFilter,
    horizontalPadding: Dp,
    onFilterChange: (CardFilter) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(CardFilter.entries, key = { it.name }) { filter ->
            val selected = filter == activeFilter
            FilterChip(
                selected = selected,
                onClick = { onFilterChange(filter) },
                leadingIcon = if (selected) ({ IconCheck() }) else null,
                label = { Text(cardFilterLabel(filter)) },
            )
        }
    }
}

@Composable
private fun cardFilterLabel(filter: CardFilter): String =
    when (filter) {
        CardFilter.ALL -> stringResource(R.string.filter_all)
        CardFilter.LOYALTY -> stringResource(R.string.filter_loyalty)
        CardFilter.GIFT_CARD -> stringResource(R.string.filter_gift_cards)
        CardFilter.MEMBERSHIP -> stringResource(R.string.filter_memberships)
    }
