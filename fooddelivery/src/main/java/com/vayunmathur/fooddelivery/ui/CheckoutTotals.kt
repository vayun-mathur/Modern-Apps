package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.domain.MoneyFormat
import com.vayunmathur.fooddelivery.network.FoodTotalLine
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

@Composable
internal fun CheckoutOrderSummary(items: List<CartItem>) {
    Text(
        stringResource(R.string.order_summary),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.semantics { heading() },
    )
    items.forEach { item ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${item.quantity}x ${item.dish.title}",
                    style = MaterialTheme.typography.bodyMedium,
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
            )
        }
    }
}

@Composable
internal fun CheckoutTotals(
    subtotalCents: Long,
    totals: List<FoodTotalLine>,
    submitting: Boolean,
) {
    Column(
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (totals.isEmpty()) {
            PriceRow(label = stringResource(R.string.subtotal), cents = subtotalCents, bold = false)
            if (submitting) {
                Text(
                    stringResource(R.string.calculating_tax_fees),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            val nonTotals = totals.filterNot { it.type.equals("total", ignoreCase = true) }
            val grandTotal = totals.lastOrNull { it.type.equals("total", ignoreCase = true) }
            nonTotals.forEach { entry ->
                PriceRow(
                    label = entry.displayText.ifBlank { entry.type },
                    cents = entry.amountCents,
                    bold = false,
                )
            }
            if (grandTotal != null) {
                Spacer(Modifier.height(2.dp))
                HorizontalDivider()
                Spacer(Modifier.height(2.dp))
                PriceRow(
                    label = grandTotal.displayText.ifBlank { stringResource(R.string.total) },
                    cents = grandTotal.amountCents,
                    bold = true,
                )
            }
        }
    }
}

@Composable
private fun PriceRow(
    label: String,
    cents: Long,
    bold: Boolean,
) {
    val style = if (bold) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium
    val weight = if (bold) FontWeight.Bold else FontWeight.Normal
    val color = if (bold) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            text = label,
            style = style,
            fontWeight = weight,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = MoneyFormat.formatCents(cents),
            style = style,
            fontWeight = weight,
            color = color,
        )
    }
}
