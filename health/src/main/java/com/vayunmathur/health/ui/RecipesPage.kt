package com.vayunmathur.health.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.Route
import com.vayunmathur.health.data.Recipe
import com.vayunmathur.health.platform.HealthViewModel
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack

/**
 * The Recipes sibling route of recipe management. Ingredients is the
 * other sibling; the shared `SwipeRouteHost` in `Navigation.kt` owns the
 * tab row, top bar and create FAB, and a swipe here switches routes
 * (replacing this entry, never pushing) rather than flipping a pager.
 * The recipe editor still pushes as its own route.
 */
@Composable
fun RecipesPage(backStack: NavBackStack<Route>, viewModel: HealthViewModel) {
    val recipes by viewModel.allRecipes.collectAsState(emptyList())
    if (recipes.isEmpty()) {
        RecipeEmptyState(
            label = stringResource(R.string.create_your_first_recipe),
            onCreate = { backStack.add(Route.RecipeEditor()) },
        )
    } else {
        RecipesList(recipes, onDeleteRecipe = { viewModel.deleteRecipe(it) }) { recipeId ->
            backStack.add(Route.RecipeEditor(recipeId))
        }
    }
}

@Composable
internal fun RecipeEmptyState(label: String, onCreate: () -> Unit) {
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
                    Text(
                        recipe.name,
                        style = com.vayunmathur.library.ui.MaterialTheme.typography.titleMedium,
                        color = HealthColors.Nutrition,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    IconButton(onClick = { onDeleteRecipe(recipe) }) {
                        IconDelete()
                    }
                }
            }
        }
    }
}
