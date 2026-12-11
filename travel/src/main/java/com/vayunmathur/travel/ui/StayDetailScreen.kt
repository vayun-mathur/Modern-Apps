package com.vayunmathur.travel.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ElevatedCard
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.library.util.sharedContainer
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.travel.R
import com.vayunmathur.travel.network.StayRateDto
import com.vayunmathur.travel.network.StayRatesDto
import com.vayunmathur.travel.platform.StayDetailActions
import com.vayunmathur.travel.platform.StayRatesState

private val STAY_DETAIL_WIDE_MAX_WIDTH = 1120.dp

/**
 * Stateless stay detail: photos, facts and room rates for one property.
 * Rendered from literals by previews (no photo URLs, so no network in
 * Layoutlib). Uses a two-column split on expanded screens so the hero photo
 * and facts sit beside rooms and rates.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StayDetailScreen(
    searchResultId: String,
    name: String,
    state: StayRatesState,
    actions: StayDetailActions,
) {
    val expanded = isExpandedWidth()
    AppScaffold(
        title = name.ifBlank { stringResource(R.string.hotel) },
        onNavigateBack = { actions.back() },
        isRefreshing = state.loading,
    ) { padding ->
        val rates = state.rates
        if (rates == null) {
            StatusBox(
                loading = state.loading,
                error = state.error,
                isEmpty = !state.loading,
                modifier = Modifier.padding(padding),
            )
            return@AppScaffold
        }
        if (expanded) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.TopCenter,
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(max = STAY_DETAIL_WIDE_MAX_WIDTH)
                        .fillMaxSize()
                        .padding(horizontal = paneContentMargin()),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    Column(
                        Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 12.dp),
                    ) {
                        StayPropertyOverview(searchResultId = searchResultId, rates = rates)
                    }
                    Column(
                        Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 12.dp),
                    ) {
                        StayRoomsList(rates = rates, actions = actions)
                    }
                }
            }
        } else {
            DesktopMaxWidthContainer(Modifier.padding(padding)) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                ) {
                    StayPropertyOverview(searchResultId = searchResultId, rates = rates)
                    HorizontalDivider()
                    StayRoomsList(rates = rates, actions = actions)
                    Column(Modifier.padding(bottom = 24.dp)) {}
                }
            }
        }
    }
}

@Composable
private fun StayPropertyOverview(searchResultId: String, rates: StayRatesDto) {
    rates.photos.firstOrNull()?.let { photo ->
        AsyncImage(
            model = photo,
            contentDescription = rates.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .sharedContainer("travel-stay-photo-$searchResultId"),
        )
    }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            rates.name.ifBlank { stringResource(R.string.hotel) },
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.sharedText("travel-stay-name-$searchResultId"),
        )
        Text(
            starLabel(rates.rating, rates.reviewScore),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.sharedText("travel-stay-rating-$searchResultId"),
        )
        if (rates.address.isNotBlank()) {
            Text(
                rates.address,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (rates.amenities.isNotEmpty()) {
            Text(
                rates.amenities.take(8).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (rates.description.isNotBlank()) {
            Text(rates.description, style = MaterialTheme.typography.bodyMedium)
        }
        val times = listOfNotNull(
            rates.checkInTime.takeIf { it.isNotBlank() }?.let { "${stringResource(R.string.check_in)} $it" },
            rates.checkOutTime.takeIf { it.isNotBlank() }?.let { "${stringResource(R.string.check_out)} $it" },
        )
        if (times.isNotEmpty()) {
            Text(
                times.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StayRoomsList(rates: StayRatesDto, actions: StayDetailActions) {
    SectionHeader(stringResource(R.string.rooms))
    rates.rooms.forEach { room ->
        Text(
            room.name.ifBlank { stringResource(R.string.room) },
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        room.rates.forEach { rate ->
            RateRow(rate) { actions.openRate(rate.id) }
        }
    }
}

@Composable
private fun RateRow(rate: StayRateDto, onSelect: () -> Unit) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clickable(role = Role.Button, onClick = onSelect)
            .semantics(mergeDescendants = true) {},
    ) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    rate.boardType.ifBlank { stringResource(R.string.room_only) }.replaceFirstChar(Char::uppercase),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    rate.cancellation,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                formatMoney(rate.totalAmount, rate.totalCurrency),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
