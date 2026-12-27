package com.vayunmathur.recipes.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCalendar
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconFavorite
import com.vayunmathur.library.ui.IconFavoriteBorder
import com.vayunmathur.library.ui.IconHealth
import com.vayunmathur.library.ui.IconRestaurant
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.IconShoppingCart
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.domain.IngredientScaler
import com.vayunmathur.recipes.domain.RecipeItem
import com.vayunmathur.recipes.ui.components.RecipeDetailBadge
import com.vayunmathur.recipes.ui.components.RecipeIngredientsCard
import com.vayunmathur.recipes.ui.components.RecipeNotesCard
import com.vayunmathur.recipes.ui.components.RecipeNutritionCard
import com.vayunmathur.recipes.ui.components.RecipeStepsCard
import com.vayunmathur.recipes.ui.components.ServingScalerCard

/** Callbacks surfaced by [RecipeDetailScreen]. */
data class RecipeDetailActions(
    val onNavigateBack: () -> Unit,
    val onSelectScaleFactor: (Double) -> Unit,
    val onOpenCustomServings: (Double) -> Unit,
    val onStartCookMode: () -> Unit,
    val onLogToHealth: (RecipeItem) -> Unit,
    val onAddToGroceries: (RecipeItem) -> Unit,
    val onAddToMealPlan: (RecipeItem) -> Unit = {},
    val onToggleFavorite: () -> Unit,
    val onOpenRatingNotes: () -> Unit,
    val onOpenExport: () -> Unit,
    val onEdit: (Long) -> Unit,
    val onDelete: (Long, String) -> Unit,
)

/**
 * Full recipe detail screen with dynamic serving scaler (`0.5×`, `1×`, `2×`, Custom),
 * live-scaled nutrition macros, 1-tap "Log to Health" via `:health`, 1-tap grocery checklist
 * sharing, Cook Mode launch, personal rating & notes, and portable export.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecipeDetailScreen(
    recipe: RecipeItem?,
    scaleFactor: Double,
    actions: RecipeDetailActions,
) {
    val scaledServings =
        remember(recipe, scaleFactor) {
            ((recipe?.servings ?: 1.0) * scaleFactor).coerceAtLeast(0.1)
        }
    val scaledIngredients =
        remember(recipe, scaleFactor) {
            recipe?.let { IngredientScaler.scaleIngredients(it.ingredients, scaleFactor) }.orEmpty()
        }
    val scaledNutrition =
        remember(recipe, scaledServings) {
            recipe?.nutrition?.scaledBy(scaledServings)
        }
    val checkedIndices = remember(recipe?.key) { mutableStateListOf<Int>() }

    AppScaffold(
        title = recipe?.title ?: stringResource(R.string.app_name),
        onNavigateBack = actions.onNavigateBack,
        actions = {
            if (recipe != null) {
                val favLabel = stringResource(R.string.a11y_toggle_favorite)
                IconButton(onClick = actions.onToggleFavorite) {
                    if (recipe.isFavorite) {
                        IconFavorite(tint = MaterialTheme.colorScheme.primary, contentDescription = favLabel)
                    } else {
                        IconFavoriteBorder(contentDescription = favLabel)
                    }
                }
                IconButton(onClick = actions.onOpenExport) { IconShare() }
                if (recipe.isEditable) {
                    IconButton(onClick = { actions.onEdit(recipe.rawId) }) { IconEdit() }
                    IconButton(onClick = { actions.onDelete(recipe.rawId, recipe.title) }) { IconDelete() }
                }
            }
        },
    ) { padding ->
        if (recipe == null) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(24.dp),
            ) {
                Text(stringResource(R.string.recipe_not_found), style = MaterialTheme.typography.titleMedium)
            }
            return@AppScaffold
        }

        val expanded = isExpandedWidth()
        DesktopMaxWidthContainer(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                RecipeHeaderSection(recipe, scaledServings, actions)
                PrimaryActionsRow(
                    onStartCookMode = actions.onStartCookMode,
                    onLogToHealth = { actions.onLogToHealth(recipe) },
                    onAddToGroceries = { actions.onAddToGroceries(recipe) },
                    onAddToMealPlan = { actions.onAddToMealPlan(recipe) },
                )
                ServingScalerCard(
                    scaleFactor = scaleFactor,
                    scaledServings = scaledServings,
                    onSelectScaleFactor = actions.onSelectScaleFactor,
                    onOpenCustomServings = { actions.onOpenCustomServings(scaledServings) },
                )

                if (scaledNutrition != null && scaledNutrition.hasAnyValue) {
                    RecipeNutritionCard(
                        recipe = recipe,
                        scaledServings = scaledServings,
                        scaledNutrition = scaledNutrition,
                        onLogToHealth = { actions.onLogToHealth(recipe) },
                    )
                }

                if (expanded) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        RecipeIngredientsCard(
                            ingredients = scaledIngredients,
                            checkedIndices = checkedIndices,
                            onAddToGroceries = { actions.onAddToGroceries(recipe) },
                            modifier = Modifier.weight(1f),
                        )
                        RecipeStepsCard(steps = recipe.steps, modifier = Modifier.weight(1.2f))
                    }
                } else {
                    RecipeIngredientsCard(
                        ingredients = scaledIngredients,
                        checkedIndices = checkedIndices,
                        onAddToGroceries = { actions.onAddToGroceries(recipe) },
                    )
                    RecipeStepsCard(steps = recipe.steps)
                }

                RecipeNotesCard(recipe, actions.onOpenRatingNotes)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecipeHeaderSection(
    recipe: RecipeItem,
    scaledServings: Double,
    actions: RecipeDetailActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (recipe.description.isNotBlank()) {
            Text(
                text = recipe.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (recipe.cuisine.isNotBlank()) RecipeDetailBadge(recipe.cuisine)
            if (recipe.category.isNotBlank()) RecipeDetailBadge(recipe.category)
            if (recipe.prepMinutes > 0) RecipeDetailBadge(stringResource(R.string.prep_time_label, recipe.prepMinutes))
            if (recipe.cookMinutes > 0) RecipeDetailBadge(stringResource(R.string.cook_time_label, recipe.cookMinutes))
            RecipeDetailBadge(
                stringResource(R.string.servings_count, IngredientScaler.formatQuantity(scaledServings)),
            )
            recipe.userRating?.let { RecipeDetailBadge(stringResource(R.string.rating_stars_value, it)) }
        }
        OutlinedButton(onClick = actions.onOpenRatingNotes) {
            IconStar()
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_rate_and_notes))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrimaryActionsRow(
    onStartCookMode: () -> Unit,
    onLogToHealth: () -> Unit,
    onAddToGroceries: () -> Unit,
    onAddToMealPlan: () -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(onClick = onStartCookMode) {
            IconRestaurant()
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_start_cook_mode))
        }
        FilledTonalButton(onClick = onLogToHealth) {
            IconHealth()
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_log_to_health))
        }
        OutlinedButton(onClick = onAddToGroceries) {
            IconShoppingCart()
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_add_to_groceries))
        }
        OutlinedButton(onClick = onAddToMealPlan) {
            IconCalendar()
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_add_to_meal_plan))
        }
    }
}
