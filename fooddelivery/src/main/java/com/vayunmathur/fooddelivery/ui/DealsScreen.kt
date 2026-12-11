package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.Deal
import com.vayunmathur.fooddelivery.data.DealProgress
import com.vayunmathur.fooddelivery.network.BitesDeals
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconEmojiEvents
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.library.util.sharedText
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.Locale

/** Concurrent per-deal progress requests in flight at once. */
private const val MAX_PARALLEL_PROGRESS = 6

/**
 * Browse every active deal on the platform. Tapping one opens its merchant so the deal
 * can be applied at checkout, where the chosen `dealId` is sent with the order.
 */
@Composable
fun DealsScreen(onMerchantClick: (Int) -> Unit) {
    var deals by remember { mutableStateOf<List<Deal>>(emptyList()) }
    var progress by remember { mutableStateOf<Map<Int, DealProgress>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        AppInit.awaitReady()
        deals = BitesDeals.getAllDeals().filter { it.isActive }
        loading = false
        // Progress is per-deal; fetch after the list so the deals render immediately, and
        // fan the round trips out rather than paying for them one after another.
        val gate = Semaphore(MAX_PARALLEL_PROGRESS)
        progress =
            coroutineScope {
                deals
                    .map { d ->
                        async { gate.withPermit { BitesDeals.getDealProgress(d.id)?.let { d.id to it } } }
                    }.awaitAll()
                    .filterNotNull()
                    .toMap()
            }
    }

    DealsContent(
        deals = deals,
        progress = progress,
        loading = loading,
        onMerchantClick = onMerchantClick,
    )
}

/** Stateless deals list for previews; [DealsScreen] owns loading and state. */
@Composable
internal fun DealsContent(
    deals: List<Deal>,
    progress: Map<Int, DealProgress>,
    loading: Boolean,
    onMerchantClick: (Int) -> Unit = {},
) {
    val margin = paneContentMargin()
    AppScaffold(topBar = {}, isRefreshing = loading) { padding ->
        when {
            loading -> Box(Modifier.fillMaxSize().padding(padding))

            deals.isEmpty() ->
                EmptyState(
                    title = stringResource(R.string.no_deals_yet),
                    message = stringResource(R.string.deals_will_appear_here),
                    icon = { IconEmojiEvents() },
                    modifier = Modifier.fillMaxSize().padding(padding),
                )

            else ->
                LazyVerticalGrid(
                columns = adaptiveGridCells(minCellSize = 300.dp),
                contentPadding = PaddingValues(horizontal = margin, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(padding),
            ) {
                // Deliberately unkeyed: Deal.id is its only identity and decodes to 0 for any
                // row the server sends without one, so a key risks the duplicate-key crash. It
                // would buy nothing anyway — `deals` is assigned once and never replaced.
                items(deals) { deal ->
                    DealCard(
                        deal = deal,
                        progress = progress[deal.id],
                        onClick =
                            if (deal.merchantId != 0) {
                                { onMerchantClick(deal.merchantId) }
                            } else {
                                null
                            },
                    )
                }
            }
        }
    }
}

@Composable
private fun DealCard(
    deal: Deal,
    progress: DealProgress?,
    onClick: (() -> Unit)?,
) {
    val body: @Composable () -> Unit = {
        Column {
            if (deal.image.isNotEmpty()) {
                AsyncImage(
                    model = deal.image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                )
            }
            Column(Modifier.padding(12.dp)) {
                Text(
                    deal.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (deal.merchantName.isNotEmpty()) {
                    // Shares the restaurant's name key with the Home card. Home and Deals are
                    // sibling routes, so only one tab destination is composed at a time and the
                    // morph never has two origins to choose from. Guarded on
                    // merchantId because a deal without one opens nothing and several such deals
                    // would collide on the same key.
                    Text(
                        deal.merchantName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier =
                            if (deal.merchantId == 0) {
                                Modifier
                            } else {
                                Modifier.sharedText("food-merchant-name-${deal.merchantId}")
                            },
                    )
                }
                if (deal.description.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        deal.description,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                val savings =
                    when {
                        deal.discountAmount > 0 -> "$%.2f off".format(Locale.US, deal.discountAmountDollars)
                        deal.discountPercent > 0 -> "%.0f%% off".format(Locale.US, deal.discountPercent)
                        else -> null
                    }
                if (savings != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        savings,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                }

                // The threshold comes from the deal, not the progress payload.
                val p = progress
                val needed = deal.minOrderCount
                if (p != null && needed > 0) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { p.fraction(needed) },
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (p.isUnlocked(needed)) {
                            stringResource(R.string.deal_unlocked)
                        } else {
                            pluralStringResource(R.plurals.deal_progress, needed, p.ordersCount, needed)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    if (onClick != null) {
        Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) { body() }
    } else {
        Card(modifier = Modifier.fillMaxWidth()) { body() }
    }
}
