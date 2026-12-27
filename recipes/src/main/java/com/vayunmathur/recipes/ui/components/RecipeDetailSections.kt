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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.domain.IngredientScaler
import com.vayunmathur.recipes.domain.RecipeItem
import com.vayunmathur.recipes.domain.RecipeNutrition
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ServingScalerCard(
    scaleFactor: Double,
    scaledServings: Double,
    onSelectScaleFactor: (Double) -> Unit,
    onOpenCustomServings: () -> Unit,
) {
    val isPreset =
        abs(scaleFactor - 0.5) < 0.01 ||
            abs(scaleFactor - 1.0) < 0.01 ||
            abs(scaleFactor - 2.0) < 0.01
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.section_servings),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text =
                        stringResource(
                            R.string.servings_count,
                            IngredientScaler.formatQuantity(scaledServings),
                        ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = abs(scaleFactor - 0.5) < 0.01,
                    onClick = { onSelectScaleFactor(0.5) },
                    label = { Text(stringResource(R.string.scale_half)) },
                )
                FilterChip(
                    selected = abs(scaleFactor - 1.0) < 0.01,
                    onClick = { onSelectScaleFactor(1.0) },
                    label = { Text(stringResource(R.string.scale_one)) },
                )
                FilterChip(
                    selected = abs(scaleFactor - 2.0) < 0.01,
                    onClick = { onSelectScaleFactor(2.0) },
                    label = { Text(stringResource(R.string.scale_double)) },
                )
                FilterChip(
                    selected = !isPreset,
                    onClick = onOpenCustomServings,
                    label = { Text(stringResource(R.string.scale_custom)) },
                )
            }
        }
    }
}

@Composable
internal fun RecipeNutritionCard(
    recipe: RecipeItem,
    scaledServings: Double,
    scaledNutrition: RecipeNutrition,
    onLogToHealth: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.section_nutrition),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                FilledTonalButton(onClick = onLogToHealth) {
                    Text(stringResource(R.string.action_log_to_health))
                }
            }
            recipe.nutrition.caloriesKcal?.let { perServing ->
                Text(
                    text =
                        stringResource(
                            R.string.nutrition_per_serving_note,
                            IngredientScaler.formatQuantity(scaledServings),
                            perServing.roundToInt(),
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            NutritionMacroStrip(nutrition = scaledNutrition)
        }
    }
}

@Composable
internal fun RecipeIngredientsCard(
    ingredients: List<String>,
    checkedIndices: MutableList<Int>,
    onAddToGroceries: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.section_ingredients),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                OutlinedButton(onClick = onAddToGroceries) {
                    Text(stringResource(R.string.action_add_to_groceries))
                }
            }
            ingredients.forEachIndexed { idx, line ->
                val checked = idx in checkedIndices
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (checked) checkedIndices.remove(idx) else checkedIndices.add(idx)
                            },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = {
                            if (it) checkedIndices.add(idx) else checkedIndices.remove(idx)
                        },
                    )
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodyMedium,
                        textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None,
                    )
                }
            }
        }
    }
}

@Composable
internal fun RecipeStepsCard(
    steps: List<String>,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.section_steps),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            steps.forEachIndexed { idx, step ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = "${idx + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    Text(
                        text = step,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
internal fun RecipeNotesCard(
    recipe: RecipeItem,
    onEditNotes: () -> Unit,
) {
    if (recipe.userNotes.isBlank() && recipe.userRating == null) return
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onEditNotes),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.section_personal_notes),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (recipe.userNotes.isNotBlank()) {
                Text(text = recipe.userNotes, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
internal fun RecipeDetailBadge(text: String) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
