package com.vayunmathur.recipes.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconKeyboardArrowLeft
import com.vayunmathur.library.ui.IconKeyboardArrowRight
import com.vayunmathur.library.ui.IconShoppingCart
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.domain.RecipeNutrition
import com.vayunmathur.recipes.domain.WeekMealSummary

/**
 * Top weekly summary card for `MealPlanScreen`: week switcher (`Previous` / `Today` / `Next`),
 * weekly calorie and macro totals, and the 1-tap "Add Week's Groceries to Todo" button.
 */
@Composable
fun MealPlanWeekSummaryCard(
    summary: WeekMealSummary,
    hasGroceries: Boolean,
    onPreviousWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onGoToToday: () -> Unit,
    onAddWeekGroceries: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val weekRangeText =
        stringResource(
            R.string.meal_plan_week_range,
            MealPlanFormatting.formatMonthDay(summary.weekStart),
            MealPlanFormatting.formatMonthDay(summary.weekEnd),
        )
    val prevDesc = stringResource(R.string.a11y_previous_week)
    val nextDesc = stringResource(R.string.a11y_next_week)

    Card(
        modifier = modifier.fillMaxWidth(),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
            ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(
                    onClick = onPreviousWeek,
                    modifier = Modifier.semantics { contentDescription = prevDesc },
                ) {
                    IconKeyboardArrowLeft()
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = weekRangeText,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text =
                            pluralStringResource(
                                R.plurals.meal_plan_meals_count,
                                summary.totalMealCount,
                                summary.totalMealCount,
                            ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onGoToToday) {
                        Text(stringResource(R.string.meal_plan_today))
                    }
                    IconButton(
                        onClick = onNextWeek,
                        modifier = Modifier.semantics { contentDescription = nextDesc },
                    ) {
                        IconKeyboardArrowRight()
                    }
                }
            }

            if (!summary.weeklyTotals.isZero) {
                Text(
                    text = stringResource(R.string.meal_plan_weekly_summary),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                NutritionMacroStrip(
                    nutrition =
                        RecipeNutrition(
                            caloriesKcal = summary.weeklyTotals.caloriesKcal,
                            proteinGrams = summary.weeklyTotals.proteinGrams,
                            carbsGrams = summary.weeklyTotals.carbsGrams,
                            fatGrams = summary.weeklyTotals.fatGrams,
                        ),
                )
            } else {
                Text(
                    text = stringResource(R.string.meal_plan_empty_week_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Button(
                onClick = onAddWeekGroceries,
                enabled = hasGroceries,
                modifier = Modifier.fillMaxWidth(),
            ) {
                IconShoppingCart()
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.meal_plan_add_week_groceries))
            }
        }
    }
}
