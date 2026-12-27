package com.vayunmathur.recipes.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.round
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.domain.RecipeNutrition
import kotlin.math.roundToInt

/** Compact pill strip displaying scaled nutrition macros (calories, protein, carbs, fat, fiber, sugar, sodium). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NutritionMacroStrip(
    nutrition: RecipeNutrition,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        nutrition.caloriesKcal?.let { kcal ->
            MacroCell(
                label = stringResource(R.string.macro_calories),
                value = stringResource(R.string.calories_short, kcal.roundToInt()),
            )
        }
        nutrition.proteinGrams?.let { g ->
            MacroCell(
                label = stringResource(R.string.macro_protein),
                value = stringResource(R.string.macro_grams_value, g.round(1).toString()),
            )
        }
        nutrition.carbsGrams?.let { g ->
            MacroCell(
                label = stringResource(R.string.macro_carbs),
                value = stringResource(R.string.macro_grams_value, g.round(1).toString()),
            )
        }
        nutrition.fatGrams?.let { g ->
            MacroCell(
                label = stringResource(R.string.macro_fat),
                value = stringResource(R.string.macro_grams_value, g.round(1).toString()),
            )
        }
        nutrition.fiberGrams?.let { g ->
            MacroCell(
                label = stringResource(R.string.macro_fiber),
                value = stringResource(R.string.macro_grams_value, g.round(1).toString()),
            )
        }
        nutrition.sugarGrams?.let { g ->
            MacroCell(
                label = stringResource(R.string.macro_sugar),
                value = stringResource(R.string.macro_grams_value, g.round(1).toString()),
            )
        }
        nutrition.sodiumMg?.let { mg ->
            MacroCell(
                label = stringResource(R.string.macro_sodium),
                value = stringResource(R.string.macro_mg_value, mg.roundToInt()),
            )
        }
    }
}

@Composable
private fun MacroCell(
    label: String,
    value: String,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
