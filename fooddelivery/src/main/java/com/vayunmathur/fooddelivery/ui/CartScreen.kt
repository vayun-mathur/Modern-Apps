package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconShoppingCart
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.paneContentMargin
import java.util.Locale

@Composable
fun CartScreen(
    items: List<CartItem>,
    onRemoveItem: (Int) -> Unit,
    onCheckout: () -> Unit,
    // Asks the host to open the modifier picker route for a cart line.
    onEditModifiers: (Int, CartItem) -> Unit = { _, _ -> },
    loading: Boolean = false,
) {
    val expanded = isExpandedWidth()
    val margin = paneContentMargin()
    AppScaffold(topBar = {}, isRefreshing = loading, refreshEnabled = false) { padding ->
        if (loading) {
            Box(Modifier.fillMaxSize().padding(padding))
        } else if (items.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.your_cart_is_empty),
                message = stringResource(R.string.add_items_from_a_restaurant),
                icon = { IconShoppingCart() },
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        } else {
            val subtotal = items.sumOf { it.totalPrice }
            if (expanded) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(horizontal = margin, vertical = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    CartItemsList(
                        items = items,
                        onRemoveItem = onRemoveItem,
                        onEditModifiers = onEditModifiers,
                        contentPadding = PaddingValues(vertical = 4.dp),
                        modifier = Modifier.weight(1f),
                    )
                    CartSummaryCard(
                        subtotal = subtotal,
                        onCheckout = onCheckout,
                        modifier = Modifier.width(360.dp),
                    )
                }
            } else {
                DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
                    Column(Modifier.fillMaxSize()) {
                        CartItemsList(
                            items = items,
                            onRemoveItem = onRemoveItem,
                            onEditModifiers = onEditModifiers,
                            contentPadding = PaddingValues(horizontal = margin, vertical = 16.dp),
                            modifier = Modifier.weight(1f),
                        )
                        CartSummaryCard(
                            subtotal = subtotal,
                            onCheckout = onCheckout,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CartItemsList(
    items: List<CartItem>,
    onRemoveItem: (Int) -> Unit,
    onEditModifiers: (Int, CartItem) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier,
    ) {
        itemsIndexed(items, key = { _, item -> item.lineId }) { index, item ->
            CartItemRow(
                item = item,
                onRemove = { onRemoveItem(index) },
                onEdit =
                    if (item.menuItem.modifierGroups.isNotEmpty()) {
                        { onEditModifiers(index, item) }
                    } else {
                        null
                    },
            )
        }
    }
}

@Composable
private fun CartSummaryCard(
    subtotal: Double,
    onCheckout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(R.string.subtotal), style = MaterialTheme.typography.bodyMedium)
                Text(
                    "$%.2f".format(Locale.US, subtotal),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(R.string.estimated_tax),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "$%.2f".format(Locale.US, subtotal * 0.09),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(R.string.total),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    "$%.2f".format(Locale.US, subtotal * 1.09),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onCheckout,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.checkout))
            }
        }
    }
}

@Composable
private fun CartItemRow(
    item: CartItem,
    onRemove: () -> Unit,
    onEdit: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "${item.quantity}x ${item.menuItem.name}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.selectedModifiers.isNotEmpty()) {
                Text(
                    item.selectedModifiers.joinToString(", ") { it.name },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            "$%.2f".format(Locale.US, item.totalPrice),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (onEdit != null) {
            IconButton(
                onClick = onEdit,
                modifier = Modifier.semantics { contentDescription = "Customize ${item.menuItem.name}" },
            ) {
                IconEdit()
            }
        }
        IconButton(
            onClick = onRemove,
            modifier = Modifier.semantics { contentDescription = "Remove ${item.menuItem.name} from cart" },
        ) {
            IconDelete(tint = MaterialTheme.colorScheme.error)
        }
    }
}
