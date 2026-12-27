package com.vayunmathur.recipes.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconFavorite
import com.vayunmathur.library.ui.IconFavoriteBorder
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.domain.RecipeItem
import com.vayunmathur.recipes.domain.RecipeSourceKind
import kotlin.math.roundToInt

/** Summary card representing one recipe in the browse/search list or tablet grid. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecipeCard(
    recipe: RecipeItem,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier =
            modifier
                .fillMaxWidth()
                .clickable(onClick = onClick),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = recipe.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (recipe.description.isNotBlank()) {
                        Text(
                            text = recipe.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val favLabel = stringResource(R.string.a11y_toggle_favorite)
                IconButton(onClick = onToggleFavorite) {
                    if (recipe.isFavorite) {
                        IconFavorite(
                            tint = MaterialTheme.colorScheme.primary,
                            contentDescription = favLabel,
                        )
                    } else {
                        IconFavoriteBorder(contentDescription = favLabel)
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SourcePill(recipe.sourceKind)
                if (recipe.cuisine.isNotBlank()) {
                    MetadataPill(recipe.cuisine)
                }
                if (recipe.effectiveTotalMinutes > 0) {
                    MetadataPill(stringResource(R.string.minutes_short, recipe.effectiveTotalMinutes))
                }
                recipe.nutrition.caloriesKcal?.let { kcal ->
                    MetadataPill(stringResource(R.string.calories_short, kcal.roundToInt()))
                }
                recipe.nutrition.proteinGrams?.let { prot ->
                    MetadataPill(stringResource(R.string.protein_short, prot.roundToInt()))
                }
                recipe.userRating?.let { rating ->
                    MetadataPill(stringResource(R.string.rating_stars_value, rating))
                }
            }
        }
    }
}

@Composable
private fun SourcePill(sourceKind: RecipeSourceKind) {
    val labelRes =
        when (sourceKind) {
            RecipeSourceKind.STARTER -> R.string.source_starter
            RecipeSourceKind.ARCHIVE -> R.string.source_archive
            RecipeSourceKind.USER -> R.string.source_my_recipe
        }
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun MetadataPill(text: String) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}
