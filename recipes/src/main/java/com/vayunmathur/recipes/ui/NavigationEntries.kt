package com.vayunmathur.recipes.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.Messenger
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.DetailPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.Route
import com.vayunmathur.recipes.domain.IngredientScaler
import com.vayunmathur.recipes.domain.MealSlot
import com.vayunmathur.recipes.domain.PlannedMeal
import com.vayunmathur.recipes.domain.RecipeExportFormat
import com.vayunmathur.recipes.domain.RecipeItem
import com.vayunmathur.recipes.intents.RecipesIntentContract
import com.vayunmathur.recipes.platform.MealPlanUiState
import com.vayunmathur.recipes.platform.RecipeEditorDraft
import com.vayunmathur.recipes.platform.RecipesImportExport
import com.vayunmathur.recipes.platform.RecipesViewModel
import com.vayunmathur.recipes.ui.components.MealPlanFormatting
import kotlinx.coroutines.launch

/** Host-owned callbacks passed from `Navigation.kt` into route entries. */
internal data class RecipesNavHostActions(
    val scaleFactorFor: (String) -> Double,
    val setScaleFactor: (String, Double) -> Unit,
    val onLaunchImportPicker: () -> Unit,
    val onStartExport: (String, RecipeExportFormat) -> Unit,
    val onLogToHealth: (RecipeItem, Double) -> Unit,
    val onLogPlannedMealToHealth: (PlannedMeal) -> Unit,
    val onShareGroceries: (RecipeItem, Double) -> Unit,
    val onSyncWeekGroceries: (MealPlanUiState) -> Unit,
)

/** Creates SAF pickers, Health Connect logging, and `:todo` grocery sync actions for `Navigation`. */
@Composable
internal fun rememberRecipesNavHostActions(viewModel: RecipesViewModel): RecipesNavHostActions {
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val scope = rememberCoroutineScope()
    val scaleFactors = remember { mutableStateMapOf<String, Double>() }
    var pendingExport by remember { mutableStateOf<Pair<String, RecipeExportFormat>?>(null) }

    val pickerError = stringResource(R.string.error_picker_unavailable)
    val healthMissingError = stringResource(R.string.error_health_not_installed)
    val shareError = stringResource(R.string.error_share_unavailable)
    val shareChooserTitle = stringResource(R.string.share_groceries_chooser)
    val emptyGroceriesError = stringResource(R.string.error_meal_plan_empty_groceries)
    val todoFallbackMsg = stringResource(R.string.status_todo_not_installed_fallback)

    val importPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) viewModel.importFromUri(uri)
        }
    val exportPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
            val req = pendingExport
            pendingExport = null
            if (uri != null && req != null) viewModel.exportToUri(req.first, req.second, uri)
        }

    return RecipesNavHostActions(
        scaleFactorFor = { key -> scaleFactors[key] ?: 1.0 },
        setScaleFactor = { key, factor -> scaleFactors[key] = factor },
        onLaunchImportPicker = { launchGuarded(messenger, pickerError) { importPicker.launch(arrayOf("*/*")) } },
        onStartExport = { recipeKey, format ->
            scope.launch {
                val recipe = viewModel.loadRecipe(recipeKey) ?: return@launch
                pendingExport = recipeKey to format
                val suggested = RecipesImportExport.suggestedFileName(recipe, format)
                launchGuarded(messenger, pickerError) { exportPicker.launch(suggested) }
            }
        },
        onLogToHealth = { recipe, scaleFactor ->
            val scaledServings = (recipe.servings * scaleFactor).coerceAtLeast(0.1)
            val intent = RecipesIntentContract.buildLogMealIntent(recipe, scaledServings)
            launchGuarded(messenger, healthMissingError) { context.startActivity(intent) }
        },
        onLogPlannedMealToHealth = { meal ->
            val recipe = meal.recipe
            if (recipe != null) {
                val intent =
                    RecipesIntentContract.buildLogMealIntent(
                        recipe = recipe,
                        scaledServings = meal.effectiveServings,
                        mealTypeOverride = RecipesIntentContract.mealTypeForSlot(meal.slot),
                    )
                launchGuarded(messenger, healthMissingError) { context.startActivity(intent) }
            }
        },
        onShareGroceries = { recipe, scaleFactor ->
            val scaledItems = IngredientScaler.scaleIngredients(recipe.ingredients, scaleFactor)
            val fallback = RecipesIntentContract.buildGroceryShareIntent(recipe, scaleFactor)
            launchTodoGroceriesWithFallback(
                context = context,
                messenger = messenger,
                items = scaledItems,
                sourceLabel = recipe.title,
                fallbackIntent = fallback,
                chooserTitle = shareChooserTitle,
                fallbackNotice = todoFallbackMsg,
                shareError = shareError,
            )
        },
        onSyncWeekGroceries = { planState ->
            if (planState.mergedGroceries.isEmpty()) {
                messenger.show(emptyGroceriesError)
            } else {
                val range =
                    context.getString(
                        R.string.meal_plan_week_range,
                        MealPlanFormatting.formatMonthDay(planState.weekSummary.weekStart),
                        MealPlanFormatting.formatMonthDay(planState.weekSummary.weekEnd),
                    )
                val sourceLabel = context.getString(R.string.meal_plan_grocery_source, range)
                val fallback =
                    RecipesIntentContract.buildMergedGroceryShareIntent(
                        title = sourceLabel,
                        items = planState.mergedGroceries,
                    )
                launchTodoGroceriesWithFallback(
                    context = context,
                    messenger = messenger,
                    items = planState.mergedGroceries,
                    sourceLabel = sourceLabel,
                    fallbackIntent = fallback,
                    chooserTitle = shareChooserTitle,
                    fallbackNotice = todoFallbackMsg,
                    shareError = shareError,
                )
            }
        },
    )
}

@Suppress("LongParameterList")
private fun launchTodoGroceriesWithFallback(
    context: Context,
    messenger: Messenger,
    items: List<String>,
    sourceLabel: String,
    fallbackIntent: Intent,
    chooserTitle: String,
    fallbackNotice: String,
    shareError: String,
) {
    val todoIntent = RecipesIntentContract.buildTodoGroceryIntent(items, sourceLabel)
    if (todoIntent != null) {
        val launchedTodo =
            try {
                context.startActivity(todoIntent)
                true
            } catch (_: ActivityNotFoundException) {
                false
            } catch (_: SecurityException) {
                false
            }
        if (launchedTodo) return
    }
    messenger.show(fallbackNotice)
    val chooser = Intent.createChooser(fallbackIntent, chooserTitle)
    launchGuarded(messenger, shareError) { context.startActivity(chooser) }
}

private fun launchGuarded(
    messenger: Messenger,
    errorText: String,
    block: () -> Unit,
) {
    try {
        block()
    } catch (_: ActivityNotFoundException) {
        messenger.show(errorText)
    } catch (_: SecurityException) {
        messenger.show(errorText)
    }
}

/** Registers all `:recipes` screen and dialog route entries on [EntryProviderScope]. */
internal fun EntryProviderScope<Route>.recipesEntries(
    backStack: NavBackStack<Route>,
    viewModel: RecipesViewModel,
    hostActions: RecipesNavHostActions,
) {
    entry<Route.Loading>(metadata = LoadingPage()) { RecipesLoadingScreen() }

    entry<Route.RecipeList>(metadata = SiblingPage()) {
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        RecipeListScreen(
            state = uiState,
            actions =
                RecipeListActions(
                    onQueryChange = viewModel::onQueryChange,
                    onFilterSelect = viewModel::onFilterSelect,
                    onRecipeClick = { backStack.add(Route.RecipeDetail(it.key)) },
                    onToggleFavorite = viewModel::toggleFavorite,
                    onCreateRecipe = { backStack.add(Route.RecipeEditor(null)) },
                    onImportRecipe = hostActions.onLaunchImportPicker,
                    onOpenArchive = { backStack.add(Route.Archive) },
                ),
        )
    }

    entry<Route.MealPlan>(metadata = SiblingPage()) {
        val mealPlanState by viewModel.mealPlanState.collectAsStateWithLifecycle()
        MealPlanScreen(
            state = mealPlanState,
            actions =
                MealPlanScreenActions(
                    onPreviousWeek = viewModel.mealPlan::previousWeek,
                    onNextWeek = viewModel.mealPlan::nextWeek,
                    onGoToToday = viewModel.mealPlan::goToCurrentWeek,
                    onAddToSlot = { dateIso, slot ->
                        backStack.add(Route.AddMealPlanDialog(dateIso = dateIso, mealSlotWire = slot.wireValue))
                    },
                    onEditMeal = { meal -> backStack.add(Route.EditMealPlanDialog(meal.id)) },
                    onLogMealToHealth = hostActions.onLogPlannedMealToHealth,
                    onRemoveMeal = { meal -> viewModel.mealPlan.removePlannedMeal(meal.id) },
                    onAddWeekGroceries = { hostActions.onSyncWeekGroceries(mealPlanState) },
                ),
        )
    }

    entry<Route.RecipeDetail>(metadata = DetailPage()) { route ->
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val mealPlanState by viewModel.mealPlanState.collectAsStateWithLifecycle()
        var loaded by remember(route.recipeKey) {
            mutableStateOf(uiState.recipes.firstOrNull { it.key == route.recipeKey })
        }
        LaunchedEffect(route.recipeKey, uiState.recipes) {
            loaded = uiState.recipes.firstOrNull { it.key == route.recipeKey }
                ?: viewModel.loadRecipe(route.recipeKey)
        }
        val scale = hostActions.scaleFactorFor(route.recipeKey)
        RecipeDetailScreen(
            recipe = loaded,
            scaleFactor = scale,
            actions =
                RecipeDetailActions(
                    onNavigateBack = { backStack.pop() },
                    onSelectScaleFactor = { hostActions.setScaleFactor(route.recipeKey, it) },
                    onOpenCustomServings = { servings ->
                        backStack.add(Route.CustomServingsDialog(route.recipeKey, servings))
                    },
                    onStartCookMode = { backStack.add(Route.CookMode(route.recipeKey, scale)) },
                    onLogToHealth = { recipe -> hostActions.onLogToHealth(recipe, scale) },
                    onAddToGroceries = { recipe -> hostActions.onShareGroceries(recipe, scale) },
                    onAddToMealPlan = { recipe ->
                        backStack.add(
                            Route.AddMealPlanDialog(
                                dateIso = mealPlanState.weekStart.toString(),
                                mealSlotWire = MealSlot.DINNER.wireValue,
                                preselectedRecipeKey = recipe.key,
                            ),
                        )
                    },
                    onToggleFavorite = { viewModel.toggleFavorite(route.recipeKey) },
                    onOpenRatingNotes = { backStack.add(Route.RatingNotesDialog(route.recipeKey)) },
                    onOpenExport = { backStack.add(Route.ExportFormatDialog(route.recipeKey)) },
                    onEdit = { recipeId -> backStack.add(Route.RecipeEditor(recipeId)) },
                    onDelete = { recipeId, title -> backStack.add(Route.DeleteRecipeDialog(recipeId, title)) },
                ),
        )
    }

    entry<Route.CookMode>(metadata = DetailPage()) { route ->
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        var loaded by remember(route.recipeKey) {
            mutableStateOf(uiState.recipes.firstOrNull { it.key == route.recipeKey })
        }
        LaunchedEffect(route.recipeKey) {
            if (loaded == null) loaded = viewModel.loadRecipe(route.recipeKey)
        }
        CookModeScreen(
            recipe = loaded,
            scaleFactor = route.scaleFactor,
            activeTimers = uiState.activeTimers,
            actions =
                CookModeActions(
                    onNavigateBack = { backStack.pop() },
                    onStartTimer = viewModel::startCookTimer,
                    onToggleTimer = viewModel::toggleCookTimer,
                    onResetTimer = viewModel::resetCookTimer,
                    onDismissTimer = viewModel::dismissCookTimer,
                ),
        )
    }

    entry<Route.RecipeEditor>(metadata = DetailPage()) { route ->
        var draft by remember(route.recipeId) { mutableStateOf(RecipeEditorDraft(recipeId = route.recipeId)) }
        LaunchedEffect(route.recipeId) {
            val id = route.recipeId ?: return@LaunchedEffect
            val existing = viewModel.loadRecipe(RecipeItem.userKey(id)) ?: return@LaunchedEffect
            draft = RecipeEditorDraft.fromRecipe(existing)
        }
        RecipeEditorScreen(
            draft = draft,
            onDraftChange = { draft = it },
            onSave = {
                viewModel.saveDraft(draft) { savedKey ->
                    backStack.pop()
                    if (route.recipeId == null) backStack.add(Route.RecipeDetail(savedKey))
                }
            },
            onNavigateBack = { backStack.pop() },
        )
    }

    entry<Route.Archive>(metadata = DetailPage()) {
        val archiveState by viewModel.archiveState.collectAsStateWithLifecycle()
        ArchiveScreen(
            state = archiveState,
            actions =
                ArchiveScreenActions(
                    onNavigateBack = { backStack.pop() },
                    onCheckManifest = viewModel::checkArchiveManifest,
                    onDownload = viewModel::downloadOfflineArchive,
                    onCancelDownload = viewModel::cancelArchiveDownload,
                    onRemoveArchive = viewModel::removeOfflineArchive,
                ),
        )
    }

    recipesDialogEntries(backStack, viewModel, hostActions)
}
