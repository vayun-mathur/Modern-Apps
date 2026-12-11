package com.vayunmathur.shop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconShoppingCart
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.shop.R
import com.vayunmathur.shop.data.CartLine
import com.vayunmathur.shop.data.Money
import com.vayunmathur.shop.domain.MoneyFormat
import com.vayunmathur.library.ui.R as UiR

/**
 * The cart page without ViewModel or scaffold, so previews render it with fixture
 * lines. Grouping by store is load-bearing (one UCP checkout per store), not cosmetic.
 */
@Composable
internal fun CartContent(
    cart: List<CartLine>,
    modifier: Modifier = Modifier,
    startingStore: Pair<String, String>? = null,
    onRemove: (CartLine) -> Unit = {},
    onCheckoutStore: (platformId: String, shopDomain: String) -> Unit = { _, _ -> },
) {
    if (cart.isEmpty()) {
        EmptyState(
            title = stringResource(R.string.cart_empty),
            modifier = modifier,
            icon = { IconShoppingCart(modifier = Modifier.size(48.dp)) },
        )
        return
    }
    // One section per store: each becomes its own checkout (UCP checkouts
    // are single-merchant), so the grouping is load-bearing, not cosmetic.
    val byShop = cart.groupBy { it.platformId to it.shopDomain }
    val horizontalMargin = paneContentMargin()
    val expanded = isExpandedWidth()
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val sideBySide = expanded && maxWidth >= 600.dp
        if (sideBySide) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = horizontalMargin),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                LazyColumn(
                    contentPadding = PaddingValues(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1.4f),
                ) {
                    byShop.forEach { (store, lines) ->
                        item(key = "header-${store.first}|${store.second}") {
                            StoreSectionHeader(lines.first().displayName)
                        }
                        items(lines, key = { "${it.platformId}|${it.shopDomain}|${it.variantId}" }) { line ->
                            CartRow(line = line, onRemove = { onRemove(line) })
                        }
                    }
                }
                LazyColumn(
                    contentPadding = PaddingValues(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    item(key = "summary") {
                        CartSummaryCard(
                            cart = cart,
                            byShop = byShop,
                            startingStore = startingStore,
                            onCheckoutStore = onCheckoutStore,
                        )
                    }
                }
            }
        } else {
            DesktopMaxWidthContainer {
                Column(Modifier.fillMaxSize()) {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = horizontalMargin, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        byShop.forEach { (store, lines) ->
                            item(key = "header-${store.first}|${store.second}") {
                                StoreSectionHeader(lines.first().displayName)
                            }
                            items(lines, key = { "${it.platformId}|${it.shopDomain}|${it.variantId}" }) { line ->
                                CartRow(line = line, onRemove = { onRemove(line) })
                            }
                            item(key = "checkout-${store.first}|${store.second}") {
                                StoreCheckoutButton(
                                    store = store,
                                    storeName = lines.first().displayName,
                                    multiStore = byShop.size > 1,
                                    enabled = startingStore == null,
                                    onCheckoutStore = onCheckoutStore,
                                )
                            }
                        }
                    }
                    CartFooter(cart = cart, horizontalMargin = horizontalMargin)
                }
            }
        }
    }
}

@Composable
private fun StoreSectionHeader(storeName: String) {
    Text(
        storeName.ifBlank { stringResource(R.string.unknown_store) },
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun StoreCheckoutButton(
    store: Pair<String, String>,
    storeName: String,
    multiStore: Boolean,
    enabled: Boolean,
    onCheckoutStore: (platformId: String, shopDomain: String) -> Unit,
) {
    Button(
        onClick = { onCheckoutStore(store.first, store.second) },
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            if (multiStore) {
                stringResource(R.string.checkout_with_store, storeName)
            } else {
                stringResource(R.string.checkout)
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CartSummaryCard(
    cart: List<CartLine>,
    byShop: Map<Pair<String, String>, List<CartLine>>,
    startingStore: Pair<String, String>?,
    onCheckoutStore: (platformId: String, shopDomain: String) -> Unit,
) {
    val totals = cartTotalsByCurrency(cart)
    Card {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.cart_summary_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Column(modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(stringResource(R.string.estimated_subtotal), style = MaterialTheme.typography.labelSmall)
                totals.forEach { total ->
                    Text(MoneyFormat.format(total), style = MaterialTheme.typography.titleLarge)
                }
            }
            byShop.forEach { (store, lines) ->
                StoreCheckoutButton(
                    store = store,
                    storeName = lines.first().displayName,
                    multiStore = byShop.size > 1,
                    enabled = startingStore == null,
                    onCheckoutStore = onCheckoutStore,
                )
            }
        }
    }
}

@Composable
private fun CartRow(
    line: CartLine,
    onRemove: () -> Unit,
) {
    val removeDescription = stringResource(R.string.remove_item_from_cart, line.productTitle)
    Card {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (line.imageUrl.isNotEmpty()) {
                // Decorative thumbnail beside the title text so TalkBack doesn't repeat the title.
                AsyncImage(
                    model = line.imageUrl,
                    contentDescription = null,
                    modifier = Modifier.size(64.dp),
                    contentScale = ContentScale.Crop,
                )
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    line.productTitle,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (line.variantTitle.isNotBlank()) {
                    Text(
                        line.variantTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    stringResource(R.string.price_times_quantity, MoneyFormat.format(line.unitPrice), line.quantity),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            TextButton(
                onClick = onRemove,
                modifier = Modifier.semantics { contentDescription = removeDescription },
            ) {
                Text(stringResource(UiR.string.remove))
            }
        }
    }
}

@Composable
private fun CartFooter(
    cart: List<CartLine>,
    horizontalMargin: Dp,
) {
    val totals = cartTotalsByCurrency(cart)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalMargin, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(stringResource(R.string.estimated_subtotal), style = MaterialTheme.typography.labelSmall)
            totals.forEach { total ->
                Text(MoneyFormat.format(total), style = MaterialTheme.typography.titleLarge)
            }
        }
    }
}

private fun cartTotalsByCurrency(cart: List<CartLine>): List<Money> =
    cart.groupBy { it.unitPrice.currency }.map { (currency, lines) ->
        Money(lines.sumOf { it.unitPrice.amount * it.quantity }, currency)
    }
