package com.vayunmathur.health

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.vayunmathur.health.platform.HealthViewModel
import com.vayunmathur.health.platform.MedicalViewModel
import com.vayunmathur.health.ui.HealthBottomBar
import com.vayunmathur.health.ui.fitnessEntries
import com.vayunmathur.health.ui.medicalEntries
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.SwipeRouteHost
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack

/**
 * Health's nav host. The recipe-management sibling group (Recipes /
 * Ingredients routes) gets its chrome from [SwipeRouteHost], which wraps
 * the single [MainNavigation]: the host's top bar, tab row, FAB and the
 * [HealthBottomBar] bottom bar are all rendered outside the `NavDisplay`,
 * so a swipe/tab switch between the sibling routes crossfades only the
 * list content while the bars stay still (only the tab indicator and
 * the FAB's target follow the current sibling). On every other route
 * the chrome hides and the same [MainNavigation] renders as before.
 */
@Composable
fun Navigation(viewModel: HealthViewModel, medicalViewModel: MedicalViewModel) {
    val backStack = rememberNavBackStack<Route>(Route.Today)
    val recipes by viewModel.allRecipes.collectAsState(emptyList())
    val ingredients by viewModel.allIngredients.collectAsState(emptyList())
    SwipeRouteHost(
        backStack = backStack,
        tabs = listOf(
            RouteTab(Route.Recipes, stringResource(R.string.recipes)),
            RouteTab(Route.Ingredients, stringResource(R.string.ingredients)),
        ),
        showChrome = { it == Route.Recipes || it == Route.Ingredients },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.recipes)) },
                navigationIcon = { IconNavigation(backStack) },
            )
        },
        // HealthBottomBar (BottomNavBar) claims IME/navigation insets itself;
        // hosted screens must not pad for them a second time.
        bottomBar = { HealthBottomBar(backStack) },
        floatingActionButton = { current ->
            when (current) {
                Route.Recipes -> if (recipes.isNotEmpty()) {
                    FloatingActionButton(onClick = { backStack.add(Route.RecipeEditor()) }) { IconAdd() }
                }
                Route.Ingredients -> if (ingredients.isNotEmpty()) {
                    FloatingActionButton(onClick = { backStack.add(Route.AddIngredientDialog) }) { IconAdd() }
                }
                else -> Unit
            }
        },
    ) {
        MainNavigation(backStack = backStack, bottomBarOwnsInsets = true) {
            fitnessEntries(backStack, viewModel)
            medicalEntries(backStack, medicalViewModel)
        }
    }
}
