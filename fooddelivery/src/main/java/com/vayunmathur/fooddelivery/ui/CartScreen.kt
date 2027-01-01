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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.domain.MoneyFormat
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconRemove
import com.vayunmathur.library.ui.IconShoppingCart
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.paneContentMargin

@Composable
fun CartScreen(
    items: List<CartItem>,
    onRemoveItem: (Int) -> Unit,
    onCheckout: () -> Unit,
    onQuantityChange: (Int, Int) -> Unit = { _, _ -> },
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
            val establishmentName = items.firstOrNull()?.establishmentName.orEmpty()
            val subtotalCents = items.sumOf { it.lineTotalCents }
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
                        establishmentName = establishmentName,
                        items = items,
                        onRemoveItem = onRemoveItem,
                        onQuantityChange = onQuantityChange,
                        onEditModifiers = onEditModifiers,
                        contentPadding = PaddingValues(vertical = 4.dp),
                        modifier = Modifier.weight(1f),
                    )
                    CartSummaryCard(
                        subtotalCents = subtotalCents,
                        onCheckout = onCheckout,
                        modifier = Modifier.width(360.dp),
                    )
                }
            } else {
                DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
                    Column(Modifier.fillMaxSize()) {
                        CartItemsList(
                            establishmentName = establishmentName,
                            items = items,
                            onRemoveItem = onRemoveItem,
                            onQuantityChange = onQuantityChange,
                            onEditModifiers = onEditModifiers,
                            contentPadding = PaddingValues(horizontal = margin, vertical = 16.dp),
                            modifier = Modifier.weight(1f),
                        )
                        CartSummaryCard(
                            subtotalCents = subtotalCents,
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
    establishmentName: String,
    items: List<CartItem>,
    onRemoveItem: (Int) -> Unit,
    onQuantityChange: (Int, Int) -> Unit,
    onEditModifiers: (Int, CartItem) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier,
    ) {
        if (establishmentName.isNotBlank()) {
            item(key = "cart-header") {
                Text(
                    text = establishmentName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { heading() },
                )
            }
        }
        itemsIndexed(items, key = { index, item -> item.lineId.ifBlank { "line-$index" } }) { index, item ->
            CartItemRow(
                item = item,
                onDecrease = { onQuantityChange(index, -1) },
                onIncrease = { onQuantityChange(index, 1) },
                onRemove = { onRemoveItem(index) },
                onEdit = { onEditModifiers(index, item) },
            )
        }
    }
}

@Composable
private fun CartSummaryCard(
    subtotalCents: Long,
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
                Text(stringResource(R.string.subtotal), style = MaterialTheme.typography.titleSmall)
                Text(
                    MoneyFormat.formatCents(subtotalCents),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.totals_calculated_at_checkout),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            HorizontalDivider()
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
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    onRemove: () -> Unit,
    onEdit: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        item.dish.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.selectedModifiers.isNotEmpty()) {
                        Text(
                            item.selectedModifiers.joinToString(", ") { it.title },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (item.note.isNotBlank()) {
                        Text(
                            stringResource(R.string.kitchen_note_preview, item.note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    MoneyFormat.formatCents(item.lineTotalCents),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onDecrease,
                        modifier = Modifier.semantics { contentDescription = "Decrease ${item.dish.title}" },
                    ) { IconRemove() }
                    Text(
                        text = item.quantity.toString(),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    IconButton(
                        onClick = onIncrease,
                        modifier = Modifier.semantics { contentDescription = "Increase ${item.dish.title}" },
                    ) { IconAdd() }
                }
                Row {
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier.semantics { contentDescription = "Customize ${item.dish.title}" },
                    ) { IconEdit() }
                    IconButton(
                        onClick = onRemove,
                        modifier = Modifier.semantics { contentDescription = "Remove ${item.dish.title} from cart" },
                    ) { IconDelete(tint = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
}
