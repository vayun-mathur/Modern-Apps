package com.vayunmathur.shop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.shop.R
import com.vayunmathur.shop.data.ProductVariant
import com.vayunmathur.shop.domain.MoneyFormat

@Composable
internal fun VariantPicker(
    variants: List<ProductVariant>,
    selectedId: String,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        variants.forEach { variant ->
            val isSelected = variant.id == selectedId
            val variantTitle = variant.title.ifBlank { stringResource(R.string.variant_default) }
            val formattedPrice = MoneyFormat.format(variant.price)
            val buttonDescription =
                if (isSelected) {
                    stringResource(R.string.selected_variant_description, variantTitle, formattedPrice)
                } else {
                    stringResource(R.string.select_variant_description, variantTitle, formattedPrice)
                }
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        variantTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!variant.available) {
                        Text(
                            stringResource(R.string.out_of_stock),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    formattedPrice,
                    style = MaterialTheme.typography.bodyMedium,
                    color =
                        if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { onSelect(variant.id) },
                    enabled = variant.available && !isSelected,
                    modifier =
                        Modifier.semantics {
                            contentDescription = buttonDescription
                            selected = isSelected
                        },
                ) {
                    Text(
                        text =
                            if (isSelected) {
                                stringResource(R.string.selected_label)
                            } else {
                                stringResource(R.string.select_label)
                            },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
