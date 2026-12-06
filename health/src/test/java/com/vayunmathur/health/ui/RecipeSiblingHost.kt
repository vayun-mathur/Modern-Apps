package com.vayunmathur.health.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.health.Route
import com.vayunmathur.health.platform.HealthViewModel
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.SwipeRouteHost
import com.vayunmathur.library.util.NavBackStack

/** Test host for the recipe sibling routes, mirroring `Navigation.kt`'s chrome. */
@Composable
fun RecipeSiblingHost(backStack: NavBackStack<Route>, viewModel: HealthViewModel) {
    SwipeRouteHost(
        showChrome = { true },
        backStack = backStack,
        tabs = listOf(
            RouteTab(Route.Recipes, "Recipes"),
            RouteTab(Route.Ingredients, "Ingredients"),
        ),
    ) { route ->
        if (route == Route.Ingredients) IngredientsPage(backStack, viewModel)
        else RecipesPage(backStack, viewModel)
    }
}
