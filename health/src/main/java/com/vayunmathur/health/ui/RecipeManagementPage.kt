@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.health.ui

import kotlin.uuid.Uuid
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.pager.rememberPagerState
import com.vayunmathur.health.data.Ingredient
import com.vayunmathur.health.data.Recipe
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconFire
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import com.vayunmathur.library.ui.R as UiR
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.Route
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.PagerTab
import com.vayunmathur.library.ui.TabStyle
import com.vayunmathur.library.ui.TabbedPagerScaffold
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.health.data.FoodDatabase
import com.vayunmathur.health.data.FoodSearchAPI
import com.vayunmathur.health.platform.HealthViewModel
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.launch
import java.text.NumberFormat

/**
 * Recipes and ingredients as two swipeable peer pages of this one
 * destination: neither tab is a route, so the pager (tap or swipe) owns the
 * selection, the lists come from the ViewModel, and the create action follows
 * the settled page. Editor and dialog destinations still push as routes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecipeManagementPage(backStack: NavBackStack<Route>, viewModel: HealthViewModel) {
    val recipes by viewModel.allRecipes.collectAsState(emptyList())
    val ingredients by viewModel.allIngredients.collectAsState(emptyList())
    val pagerState = rememberPagerState(pageCount = { 2 })
    val currentPage = pagerState.currentPage
    val recipesEmpty = recipes.isEmpty()
    val ingredientsEmpty = ingredients.isEmpty()
    val isListEmpty = if (currentPage == 0) recipesEmpty else ingredientsEmpty

    TabbedPagerScaffold(
        pagerState = pagerState,
        tabStyle = TabStyle.PrimaryTabRow,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.recipes)) },
                navigationIcon = { IconNavigation(backStack) },
            )
        },
        floatingActionButton = {
            if (!isListEmpty) {
                FloatingActionButton(onClick = {
                    if (currentPage == 0) {
                        backStack.add(Route.RecipeEditor())
                    } else {
                        backStack.add(Route.AddIngredientDialog)
                    }
                }) {
                    IconAdd()
                }
            }
        },
        tabs = listOf(
            PagerTab(stringResource(R.string.recipes)) {
                if (recipesEmpty) {
                    RecipeEmptyState(
                        label = stringResource(R.string.create_your_first_recipe),
                        onCreate = { backStack.add(Route.RecipeEditor()) },
                    )
                } else {
                    RecipesList(recipes, onDeleteRecipe = { viewModel.deleteRecipe(it) }) { recipeId ->
                        backStack.add(Route.RecipeEditor(recipeId))
                    }
                }
            },
            PagerTab(stringResource(R.string.ingredients)) {
                Column(Modifier.fillMaxSize()) {
                    // Ingredient search depends on the bundled food database, so its
                    // first-run state belongs on the Ingredients page.
                    FoodDatabaseCard(viewModel, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    if (ingredientsEmpty) {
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
            },
        ),
    )
}

@Composable
private fun RecipeEmptyState(label: String, onCreate: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Button(onClick = onCreate) {
            IconAdd()
            Spacer(Modifier.width(8.dp))
            Text(label)
        }
    }
}

@Composable
internal fun RecipesList(recipes: List<Recipe>, onDeleteRecipe: (Recipe) -> Unit, onRecipeClick: (String) -> Unit) {
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(recipes, key = { it.id }) { recipe ->
            Card(
                modifier = Modifier.fillMaxWidth().clickable { onRecipeClick(recipe.id) }
            ) {
                Row(modifier = Modifier.padding(16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(recipe.name, style = MaterialTheme.typography.titleMedium, color = HealthColors.Nutrition)
                    IconButton(onClick = { onDeleteRecipe(recipe) }) {
                        IconDelete()
                    }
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
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(ingredients, key = { it.id }) { ingredient ->
            Card(modifier = Modifier.fillMaxWidth().clickable { onRenameIngredient(ingredient) }) {
                Row(modifier = Modifier.padding(16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(ingredient.displayName, style = MaterialTheme.typography.titleMedium)
                        if (ingredient.customName != null) {
                            Text(stringResource(R.string.original_1, ingredient.originalName), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { onToggleIngredient(ingredient) }) {
                            if (ingredient.isRecipe) IconFire() else IconFire(tint = MaterialTheme.colorScheme.outline)
                        }
                        IconButton(onClick = { onDeleteIngredient(ingredient) }) {
                            IconDelete()
                        }
                    }
                }
            }
        }
    }
}
