package com.vayunmathur.recipes.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.IconCalendar
import com.vayunmathur.library.ui.IconMenuBook
import com.vayunmathur.library.util.BottomBarItem
import com.vayunmathur.library.util.BottomNavBar
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.Route

/** Shared top-level bottom navigation bar switching between the Recipes catalog and Weekly Meal Plan. */
@Composable
fun RecipesBottomBar(
    backStack: NavBackStack<Route>,
    currentPage: Route,
) {
    val active = if (currentPage == Route.Loading) Route.RecipeList else currentPage
    val pages =
        listOf(
            BottomBarItem(
                name = stringResource(R.string.nav_recipes),
                route = Route.RecipeList,
                icon = { IconMenuBook() },
            ),
            BottomBarItem(
                name = stringResource(R.string.nav_meal_plan),
                route = Route.MealPlan,
                icon = { IconCalendar() },
            ),
        )
    BottomNavBar(
        backStack = backStack,
        pages = pages,
        currentPage = active,
    )
}
