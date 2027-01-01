package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.domain.MoneyFormat
import com.vayunmathur.fooddelivery.network.FoodDish
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

@Composable
internal fun DishRow(
    dish: FoodDish,
    horizontalMargin: Dp = 16.dp,
    onAdd: () -> Unit,
    onCustomize: () -> Unit = onAdd,
) {
    val customizable = dish.hasModifiers || dish.modifierGroups.isNotEmpty()
    val actionDesc =
        if (customizable) {
            "Customize ${dish.title}"
        } else {
            "Add ${dish.title} to cart"
        }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onCustomize)
            .padding(horizontal = horizontalMargin, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                dish.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (dish.description.isNotEmpty()) {
                Text(
                    dish.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                MoneyFormat.formatCents(dish.priceCents),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
            )
            if (customizable) {
                Text(
                    stringResource(R.string.customizable),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        val image = dish.imageUrl.orEmpty()
        if (image.isNotEmpty()) {
            AsyncImage(
                model = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)),
            )
            Spacer(Modifier.width(4.dp))
        }
        IconButton(
            onClick = onAdd,
            modifier = Modifier.semantics { contentDescription = actionDesc },
        ) {
            IconAdd(tint = MaterialTheme.colorScheme.primary)
        }
    }
}
