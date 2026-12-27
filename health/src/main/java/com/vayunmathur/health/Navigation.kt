package com.vayunmathur.health

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.health.platform.HealthViewModel
import com.vayunmathur.health.platform.MedicalViewModel
import com.vayunmathur.health.ui.HealthBottomBar
import com.vayunmathur.health.ui.fitnessEntries
import com.vayunmathur.health.ui.medicalEntries
import com.vayunmathur.library.intents.health.LogMealContract
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.ui.SwipeRouteHost
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/**
 * Health's nav host. Starts on [Route.Loading] via [rememberLoadingNavBackStack]
 * until [HealthViewModel.hasLoaded] flips true, then resolves to [Route.Today].
 * The recipe-management sibling group (Recipes / Ingredients routes) gets its
 * chrome from [SwipeRouteHost], which wraps the single [MainNavigation]: the
 * host's top bar, tab row, FAB and the [HealthBottomBar] bottom bar are all
 * rendered outside the `NavDisplay`, so a swipe/tab switch between the sibling
 * routes crossfades only the list content while the bars stay still (only the
 * tab indicator and the FAB's target follow the current sibling). On every
 * other route the recipe top chrome hides. [HealthBottomBar] is top-level
 * chrome: it shows only on the four tab routes, the recipe/ingredient
 * siblings and startup loading — a detail or editor pushed over a tab
 * (recipe editor, chart/sleep/exercise details, medical editors) hides it
 * until the user navigates back.
 */
@Composable
fun Navigation(
    viewModel: HealthViewModel,
    medicalViewModel: MedicalViewModel,
    pendingExternalMeal: LogMealContract.Payload? = null,
    onConsumeExternalMeal: () -> Unit = {},
) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    LaunchedEffect(viewModel, today) {
        viewModel.ensureInitialLoad(today)
    }
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.Today },
    )
    LaunchedEffect(hasLoaded, pendingExternalMeal) {
        val meal = pendingExternalMeal
        if (hasLoaded && meal != null) {
            if (backStack.last() != Route.NutritionDetails) {
                backStack.reset(Route.NutritionDetails)
            }
            backStack.add(
                Route.ExternalLogMealDialog(
                    title = meal.title,
                    servings = meal.servings,
                    caloriesKcal = meal.caloriesKcal,
                    proteinGrams = meal.proteinGrams,
                    carbsGrams = meal.carbsGrams,
                    fatGrams = meal.fatGrams,
                    fiberGrams = meal.fiberGrams,
                    sugarGrams = meal.sugarGrams,
                    sodiumMg = meal.sodiumMg,
                    mealTypeWire = meal.mealType.wireValue,
                ),
            )
            onConsumeExternalMeal()
        }
    }
    val recipes by viewModel.allRecipes.collectAsState(emptyList())
    val ingredients by viewModel.allIngredients.collectAsState(emptyList())
    SwipeRouteHost(
        backStack = backStack,
        tabs = listOf(
            RouteTab(Route.Recipes, stringResource(R.string.recipes)),
            RouteTab(Route.Ingredients, stringResource(R.string.ingredients)),
        ),
        loadingRoute = Route.Loading,
        showChrome = { it == Route.Recipes || it == Route.Ingredients },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.recipes)) },
                navigationIcon = { IconNavigation(backStack) },
            )
        },
        // HealthBottomBar (BottomNavBar) claims IME/navigation insets itself;
        // hosted screens must not pad for them a second time. It renders
        // only on top-level routes; on a pushed route an invisible spacer
        // claims the same insets instead (the IME is consumed inside this
        // host, so the pushed screen cannot read it itself), which keeps
        // MainNavigation's bottomBarOwnsInsets claim below truthful and
        // lifts the pushed screen above the keyboard.
        bottomBar = {
            when (backStack.last()) {
                Route.Loading, Route.Today, Route.NutritionDetails, Route.Body,
                Route.Medical, Route.Recipes, Route.Ingredients,
                -> HealthBottomBar(backStack)
                else -> Box(
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(
                            WindowInsets.navigationBars.union(WindowInsets.ime),
                        ),
                )
            }
        },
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
