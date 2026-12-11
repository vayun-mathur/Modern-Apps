package com.vayunmathur.health.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.Route
import com.vayunmathur.health.data.Ingredient
import com.vayunmathur.health.platform.HealthViewModel
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconFire
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.NavBackStack

/**
 * The Ingredients sibling route of recipe management (Recipes is the
 * other sibling; see [RecipesPage]). The food-database card lives here
 * because ingredient search depends on the bundled database. Rename and
 * add still push as dialog routes over this destination.
 */
@Composable
fun IngredientsPage(backStack: NavBackStack<Route>, viewModel: HealthViewModel) {
    val ingredients by viewModel.allIngredients.collectAsState(emptyList())
    DesktopMaxWidthContainer(maxWidth = 1040.dp) {
        Column(Modifier.fillMaxSize()) {
            FoodDatabaseCard(viewModel, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            if (ingredients.isEmpty()) {
                RecipeEmptyState(
                    label = stringResource(R.string.add_your_first_ingredient),
                    onCreate = { backStack.add(Route.AddIngredientDialog) },
                )
            } else {
                IngredientsList(
                    ingredients,
                    onToggleIngredient = { viewModel.updateIngredient(it.copy(isRecipe = !it.isRecipe)) },
                    onDeleteIngredient = { viewModel.deleteIngredient(it) },
                ) { ingredient ->
                    backStack.add(Route.RenameIngredientDialog(ingredient.id))
                }
            }
        }
    }
}

@Composable
internal fun IngredientsList(
    ingredients: List<Ingredient>,
    onToggleIngredient: (Ingredient) -> Unit,
    onDeleteIngredient: (Ingredient) -> Unit,
    onRenameIngredient: (Ingredient) -> Unit,
) {
    if (isExpandedWidth()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyVerticalGrid(
                columns = adaptiveGridCells(minCellSize = 320.dp),
                modifier = Modifier.widthIn(max = 1040.dp).fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                gridItems(ingredients, key = { it.id }) { ingredient ->
                    IngredientRowCard(ingredient, onToggleIngredient, onDeleteIngredient, onRenameIngredient)
                }
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(ingredients, key = { it.id }) { ingredient ->
                IngredientRowCard(ingredient, onToggleIngredient, onDeleteIngredient, onRenameIngredient)
            }
        }
    }
}

@Composable
private fun IngredientRowCard(
    ingredient: Ingredient,
    onToggleIngredient: (Ingredient) -> Unit,
    onDeleteIngredient: (Ingredient) -> Unit,
    onRenameIngredient: (Ingredient) -> Unit,
) {
    val toggleLabel = stringResource(R.string.a11y_standalone_meal_toggle, ingredient.displayName)
    val toggleState = stringResource(if (ingredient.isRecipe) R.string.a11y_enabled else R.string.a11y_disabled)
    Card(modifier = Modifier.fillMaxWidth().clickable { onRenameIngredient(ingredient) }) {
        Row(
            modifier = Modifier.padding(16.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    ingredient.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (ingredient.customName != null) {
                    Text(
                        stringResource(R.string.original_1, ingredient.originalName),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { onToggleIngredient(ingredient) },
                    modifier = Modifier.semantics {
                        role = Role.Switch
                        contentDescription = toggleLabel
                        stateDescription = toggleState
                    },
                ) {
                    if (ingredient.isRecipe) IconFire() else IconFire(tint = MaterialTheme.colorScheme.outline)
                }
                IconButton(onClick = { onDeleteIngredient(ingredient) }) {
                    IconDelete()
                }
            }
        }
    }
}
