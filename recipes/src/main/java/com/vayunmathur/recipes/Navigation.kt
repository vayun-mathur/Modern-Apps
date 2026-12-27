package com.vayunmathur.recipes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.recipes.platform.RecipesViewModel
import com.vayunmathur.recipes.ui.recipesEntries
import com.vayunmathur.recipes.ui.rememberRecipesNavHostActions

/**
 * Top-level navigation host for `:recipes`.
 *
 * Starts on [Route.Loading] via [rememberLoadingNavBackStack] until [RecipesViewModel.uiState]
 * reports `hasLoaded`, then resolves in place to [Route.RecipeList].
 */
@Composable
fun Navigation(viewModel: RecipesViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val archiveState by viewModel.archiveState.collectAsStateWithLifecycle()
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = uiState.hasLoaded,
            target = { Route.RecipeList },
        )
    val hostActions = rememberRecipesNavHostActions(viewModel)

    MainNavigation(backStack) {
        recipesEntries(
            backStack = backStack,
            viewModel = viewModel,
            uiState = uiState,
            archiveState = archiveState,
            hostActions = hostActions,
        )
    }
}
