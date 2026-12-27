package com.vayunmathur.health.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.records.SleepSessionRecord
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.health.R
import com.vayunmathur.health.data.AllergyCategory
import com.vayunmathur.health.data.AllergyCriticality
import com.vayunmathur.health.data.ConditionEntry
import com.vayunmathur.health.data.ConditionStatus
import com.vayunmathur.health.data.ExerciseData
import com.vayunmathur.health.data.ExerciseLapData
import com.vayunmathur.health.data.ExerciseSegmentData
import com.vayunmathur.health.data.FoodDatabase
import com.vayunmathur.health.data.FoodSearchAPI
import com.vayunmathur.health.data.HealthProfile
import com.vayunmathur.health.data.Ingredient
import com.vayunmathur.health.data.LabDocument
import com.vayunmathur.health.data.LabResultEntry
import com.vayunmathur.health.data.MedicationEntry
import com.vayunmathur.health.data.MedicationStatus
import com.vayunmathur.health.data.NutritionData
import com.vayunmathur.health.data.PregnancyStatus
import com.vayunmathur.health.data.Recipe
import com.vayunmathur.health.data.Record
import com.vayunmathur.health.data.RecordType
import com.vayunmathur.health.data.RepeatUnit
import com.vayunmathur.health.data.ServingUnit
import com.vayunmathur.health.data.SleepData
import com.vayunmathur.health.data.SleepStage
import com.vayunmathur.health.data.SmokingStatus
import com.vayunmathur.health.domain.ExtractedLabResult
import com.vayunmathur.health.domain.SocialHistoryQuestions
import com.vayunmathur.health.platform.HealthConnectAvailability
import com.vayunmathur.health.platform.MedicalViewModel
import com.vayunmathur.health.platform.MetricDetailsActions
import com.vayunmathur.health.platform.MetricDetailsUiState
import com.vayunmathur.health.platform.NutritionActions
import com.vayunmathur.health.platform.NutritionUiState
import com.vayunmathur.health.platform.TodayActions
import com.vayunmathur.health.platform.TodayUiState
import com.vayunmathur.health.ui.components.AnswerPickerDialog
import com.vayunmathur.health.ui.components.DosageTimingSection
import com.vayunmathur.health.ui.components.MedicalStorageNotice
import com.vayunmathur.health.ui.components.MetricRow
import com.vayunmathur.health.ui.components.PickerField
import com.vayunmathur.health.ui.components.ReminderToggleSection
import com.vayunmathur.health.ui.dialogs.AboutYouOptionDialog
import com.vayunmathur.health.ui.dialogs.LogHydrationDialogContent
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.DashboardSectionDivider
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.ExperimentalMaterial3ExpressiveApi
import com.vayunmathur.library.ui.FormSection
import com.vayunmathur.library.ui.IconAttachment
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconDirectionsWalk
import com.vayunmathur.library.ui.IconFavorite
import com.vayunmathur.library.ui.IconFire
import com.vayunmathur.library.ui.IconMedication
import com.vayunmathur.library.ui.IconMonitorHeart
import com.vayunmathur.library.ui.IconScience
import com.vayunmathur.library.ui.IconUpload
import com.vayunmathur.library.ui.IconVaccine
import com.vayunmathur.library.ui.IconWarning
import com.vayunmathur.library.ui.LabeledTextField
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedCard
import com.vayunmathur.library.ui.PermissionWall
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.SettingsExposedSelectRow
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.ToggleFloatingActionButton
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"
private val TODAY = LocalDate(2026, 1, 17)
private val FIXED_INSTANT = Instant.parse("2026-01-17T08:00:00Z")
private val FIXED_PRIOR_INSTANT = Instant.parse("2025-11-10T08:00:00Z")

private val PREVIEW_OATS = Ingredient(
    id = "oats",
    originalName = "Rolled oats",
    nutritionData = NutritionData(protein = 13.0, carbohydrates = 60.0, fat = 7.0, calories = 379.0),
)

@Composable
private fun PreviewMedicalFabMenuItem(
    label: String,
    icon: @Composable () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            icon()
            Text(text = label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * Translator-context previews (`group = "translate"`) covering every non-store UI state
 * (empty states, error states, forms, pickers, dialogs, snackbars) so `strings.json`
 * carries an exact red-box highlight for every translatable UI string in `:health`.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
class TranslatePreviews {

    @PreviewTest
    @Preview(name = "90-permissions-wall", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90PermissionsWall() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    PermissionWall(
                        title = stringResource(R.string.grant_permissions),
                        actionLabel = stringResource(R.string.grant_permissions),
                        rationale = stringResource(R.string.grant_permissions_rationale),
                        icon = { IconFavorite() },
                        onRequest = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-health-connect-update-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91HealthConnectUpdateFailed() {
        DynamicTheme(darkTheme = true) {
            HealthConnectRequiredPage(
                availability = HealthConnectAvailability.UPDATE_REQUIRED,
                initialInstallFailed = true,
                onInstall = { false },
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-permissions-rationale", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92PermissionsRationale() {
        DynamicTheme(darkTheme = true) {
            PermissionsRationaleContent(onClose = {})
        }
    }

    @PreviewTest
    @Preview(name = "93-bar-chart-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93BarChartEmpty() {
        DynamicTheme(darkTheme = true) {
            BarChartDetailsScreen(
                state = MetricDetailsUiState(
                    config = HealthMetricConfig.ENERGY,
                    today = TODAY,
                    data = MetricDashboardData(chartData = emptyList()),
                    hasLoaded = true,
                ),
                actions = MetricDetailsActions.Noop,
                initialTab = 2,
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-bar-chart-selected", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94BarChartSelected() {
        val days = listOf(
            "Sun" to 420.0,
            "Mon" to 580.0,
            "Tue" to 510.0,
            "Wed" to 640.0,
            "Thu" to 490.0,
            "Fri" to 720.0,
            "Sat" to 550.0,
        )
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.metric_active_calories), onNavigateBack = {}) { padding ->
                Box(Modifier.padding(padding).padding(16.dp)) {
                    GenericBarChart(
                        data = days,
                        totalBarCount = days.size,
                        goalValue = HealthMetricConfig.ACTIVE_CALORIES.dailyGoal,
                        barColor = HealthColors.Activity,
                        goalColor = MaterialTheme.colorScheme.outline,
                        initialSelectedIndex = 3,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-metric-catalog-rows", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95MetricCatalogRows() {
        val rows = listOf(
            Triple(R.string.metric_energy_burned, "2,180", "cal"),
            Triple(R.string.metric_active_calories, "540", "cal"),
            Triple(R.string.metric_basal_metabolic_rate, "1,640", "cal"),
            Triple(R.string.metric_elevation_gained, "84", "m"),
            Triple(R.string.metric_floors_climbed, "12", "fl"),
            Triple(R.string.metric_blood_glucose, "94", "mg/dL"),
            Triple(R.string.metric_vo2_max, "46.2", "ml/kg/min"),
            Triple(R.string.metric_skin_temp_variation, "+0.2", "°C"),
            Triple(R.string.metric_breathing_rate, "15.4", "brpm"),
            Triple(R.string.metric_heart_rate_variability, "54", "ms"),
        )
        DynamicTheme(darkTheme = true) {
            LazyListScaffold(
                title = stringResource(R.string.app_name),
                horizontalPadding = 16.dp,
            ) {
                item {
                    DashboardSection(accentColor = HealthColors.Activity) {
                        rows.forEachIndexed { idx, (labelRes, value, unit) ->
                            if (idx > 0) DashboardSectionDivider()
                            MetricRow(
                                label = stringResource(labelRes),
                                value = value,
                                unit = unit,
                                leadingIcon = { m, c ->
                                    if (idx < 3) IconFire(m, c)
                                    else if (idx < 5) IconDirectionsWalk(m, c)
                                    else IconFavorite(m, c)
                                },
                                leadingTint = if (idx < 5) HealthColors.Activity else HealthColors.Vitals,
                            )
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-sleep-graph-and-header", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96SleepGraphAndHeader() {
        val start = Instant.parse("2026-01-16T23:00:00Z").toEpochMilli()
        val hour = 3_600_000L
        val stages = listOf(
            SleepStage(start, start + 15 * 60_000L, SleepSessionRecord.STAGE_TYPE_AWAKE),
            SleepStage(start + 15 * 60_000L, start + 2 * hour, SleepSessionRecord.STAGE_TYPE_LIGHT),
            SleepStage(start + 2 * hour, start + 4 * hour, SleepSessionRecord.STAGE_TYPE_DEEP),
            SleepStage(start + 4 * hour, start + 5 * hour + 30 * 60_000L, SleepSessionRecord.STAGE_TYPE_REM),
            SleepStage(start + 5 * hour + 30 * 60_000L, start + 7 * hour, SleepSessionRecord.STAGE_TYPE_LIGHT),
        )
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.metric_sleep), onNavigateBack = {}) { padding ->
                Column(Modifier.padding(padding).fillMaxSize()) {
                    SleepDayHeader(
                        headerLabel = stringResource(R.string.nav_today),
                        canGoPrevious = true,
                        canGoNext = true,
                        onPrevious = {},
                        onNext = {},
                    )
                    SleepDayContent(
                        record = Record(
                            id = "sleep-graph",
                            index = 0,
                            type = RecordType.Sleep,
                            startTime = Instant.ofEpochMilli(start),
                            endTime = Instant.ofEpochMilli(start + 7 * hour),
                            value = 7.0,
                            sleepData = SleepData(
                                awakeDurationMillis = 15 * 60_000L,
                                remDurationMillis = 90 * 60_000L,
                                lightDurationMillis = 195 * 60_000L,
                                deepDurationMillis = 120 * 60_000L,
                                stagesJson = Json.encodeToString(stages),
                            ),
                        ),
                        hasLoaded = true,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-sleep-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97SleepLoading() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.metric_sleep), onNavigateBack = {}) { padding ->
                Box(Modifier.padding(padding).fillMaxSize()) {
                    SleepDayContent(record = null, hasLoaded = false)
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-exercise-full-card", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98ExerciseFullCard() {
        val start = Instant.parse("2026-01-17T07:00:00Z").toEpochMilli()
        val segments = listOf(
            ExerciseSegmentData(start, start + 15 * 60_000L, 56, 12),
            ExerciseSegmentData(start + 15 * 60_000L, start + 30 * 60_000L, 48, 0),
        )
        val laps = listOf(
            ExerciseLapData(start, start + 15 * 60_000L, 2500.0),
            ExerciseLapData(start + 15 * 60_000L, start + 30 * 60_000L, 2500.0),
        )
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.metric_exercise_duration), onNavigateBack = {}) { padding ->
                ExerciseDetailsContent(
                    records = listOf(
                        Record(
                            id = "exercise-full",
                            index = 0,
                            type = RecordType.Exercise,
                            startTime = Instant.ofEpochMilli(start),
                            endTime = Instant.ofEpochMilli(start + 30 * 60_000L),
                            value = 30.0,
                            exerciseData = ExerciseData(
                                title = "Track intervals",
                                notes = "Felt steady on both laps.",
                                segmentsJson = Json.encodeToString(segments),
                                lapsJson = Json.encodeToString(laps),
                                hasRoute = true,
                            ),
                        ),
                    ),
                    topPadding = padding.calculateTopPadding(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99-exercise-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99ExerciseEmpty() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.metric_exercise_duration), onNavigateBack = {}) { padding ->
                EmptyState(
                    title = stringResource(R.string.no_workouts),
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "100-nutrition-empty-fab", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100NutritionEmptyFab() {
        DynamicTheme(darkTheme = true) {
            NutritionScreen(
                state = NutritionUiState(totals = NutritionData(), mealCount = 0, mealCalories = 0.0),
                actions = NutritionActions.Noop,
                initialFabExpanded = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "101-nutrition-breakdown-fallback", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101NutritionBreakdownFallback() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.nutrition_breakdown), onNavigateBack = {}) { padding ->
                NutritionBreakdownContent(
                    dayLabel = stringResource(R.string.nav_today),
                    breakdownRows = listOf(hydrationNutrient to 1.5),
                    allLogs = listOf(
                        Record(
                            id = "meal-fallback",
                            index = 0,
                            type = RecordType.Nutrition,
                            startTime = FIXED_INSTANT,
                            endTime = FIXED_INSTANT,
                            value = 1.0,
                            nutritionData = NutritionData(protein = 24.0, carbohydrates = 40.0, fat = 12.0, calories = 364.0),
                            metadata = null,
                        ),
                    ),
                    onDeleteLog = {},
                    topPadding = padding.calculateTopPadding() + 8.dp,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "102-recipes-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102RecipesEmpty() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.recipes), onNavigateBack = {}) { padding ->
                Box(Modifier.padding(padding).fillMaxSize()) {
                    RecipeEmptyState(
                        label = stringResource(R.string.create_your_first_recipe),
                        onCreate = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "103-food-db-and-ingredients-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103FoodDbAndIngredientsEmpty() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.ingredients), onNavigateBack = {}) { padding ->
                Column(
                    modifier = Modifier.padding(padding).padding(16.dp).fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FoodDatabaseCardContent(status = FoodDatabase.Status.Absent, onRetry = {})
                    FoodDatabaseCardContent(
                        status = FoodDatabase.Status.Preparing(productsWritten = 120_000L, totalProducts = 465_000L),
                        onRetry = {},
                    )
                    FoodDatabaseCardContent(
                        status = FoodDatabase.Status.Failed("Unpack interrupted", installed = null),
                        onRetry = {},
                    )
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        RecipeEmptyState(
                            label = stringResource(R.string.add_your_first_ingredient),
                            onCreate = {},
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "104-recipe-editor-create", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104RecipeEditorCreate() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.create_recipe), onNavigateBack = {}) { padding ->
                RecipeEditorContent(
                    recipeName = "",
                    onRecipeNameChange = {},
                    recipeIngredients = emptyList(),
                    saveEnabled = false,
                    onAddIngredient = {},
                    onEditIngredient = {},
                    onDeleteIngredient = {},
                    onSave = {},
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "105-recipe-editor-edit", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105RecipeEditorEdit() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.edit_recipe), onNavigateBack = {}) { padding ->
                RecipeEditorContent(
                    recipeName = "Oat bowl",
                    onRecipeNameChange = {},
                    recipeIngredients = listOf(
                        RecipeIngredientData(
                            ingredient = PREVIEW_OATS,
                            unit = ServingUnit(id = "unit-g", ingredientId = "oats", name = "g", grams = 1.0),
                            quantity = 80.0,
                        ),
                    ),
                    saveEnabled = true,
                    onAddIngredient = {},
                    onEditIngredient = {},
                    onDeleteIngredient = {},
                    onSave = {},
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "106-ingredient-search-results", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106IngredientSearchResults() {
        DynamicTheme(darkTheme = true) {
            IngredientSearchDialogContent(
                query = "oats",
                onQueryChange = {},
                includeLocal = true,
                localResults = listOf(PREVIEW_OATS),
                remoteResults = listOf(FoodSearchAPI.SearchResult(id = 42L, displayName = "Steel-cut oats")),
                isLoading = false,
                hasSearched = true,
                foodDbStatus = FoodDatabase.Status.Ready(FoodDatabase.Meta(schemaVersion = 6, rows = 465_000L)),
                onSearch = {},
                onRetryFoodDb = {},
                onLocalSelected = {},
                onRemoteSelected = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "107-ingredient-search-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview107IngredientSearchEmpty() {
        DynamicTheme(darkTheme = true) {
            IngredientSearchDialogContent(
                query = "zzzz",
                onQueryChange = {},
                includeLocal = true,
                localResults = emptyList(),
                remoteResults = emptyList(),
                isLoading = false,
                hasSearched = true,
                foodDbStatus = FoodDatabase.Status.Ready(FoodDatabase.Meta(schemaVersion = 6, rows = 465_000L)),
                onSearch = {},
                onRetryFoodDb = {},
                onLocalSelected = {},
                onRemoteSelected = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "108-ingredient-quantity-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview108IngredientQuantityDialog() {
        val unitG = ServingUnit(id = "unit-g", ingredientId = "oats", name = "g", grams = 1.0)
        DynamicTheme(darkTheme = true) {
            IngredientQuantityDialogContent(
                ingredientName = "Rolled oats",
                quantityStr = "80",
                onQuantityChange = {},
                selectedUnit = unitG,
                availableUnits = listOf(unitG),
                onUnitSelected = {},
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "109-hydration-liters", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview109HydrationLiters() {
        DynamicTheme(darkTheme = true) {
            LogHydrationDialogContent(
                quantity = "1.5",
                onQuantityChange = {},
                selectedUnit = HydrationUnit.Liters,
                onUnitChange = {},
                onConfirm = { _, _ -> },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "110-hydration-ounces", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview110HydrationOunces() {
        DynamicTheme(darkTheme = true) {
            LogHydrationDialogContent(
                quantity = "16",
                onQuantityChange = {},
                selectedUnit = HydrationUnit.Ounces,
                onUnitChange = {},
                onConfirm = { _, _ -> },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "111-hydration-cups", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview111HydrationCups() {
        DynamicTheme(darkTheme = true) {
            LogHydrationDialogContent(
                quantity = "2",
                onQuantityChange = {},
                selectedUnit = HydrationUnit.Cups,
                onUnitChange = {},
                onConfirm = { _, _ -> },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "112-log-meal-recipe", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview112LogMealRecipe() {
        DynamicTheme(darkTheme = true) {
            LogMealDialogContent(
                allLoggables = listOf(Loggable.RecipeWrapper(Recipe(id = "r1", name = "Oat bowl"))),
                selectedLoggable = null,
                onSelectLoggable = {},
                quantityStr = "1",
                onQuantityChange = {},
                isValid = false,
                onSubmit = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "113-log-meal-ingredient", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview113LogMealIngredient() {
        val ing = Loggable.IngredientWrapper(PREVIEW_OATS)
        DynamicTheme(darkTheme = true) {
            LogMealDialogContent(
                allLoggables = listOf(
                    Loggable.RecipeWrapper(Recipe(id = "r1", name = "Oat bowl")),
                    ing,
                ),
                selectedLoggable = ing,
                onSelectLoggable = {},
                quantityStr = "1.5",
                onQuantityChange = {},
                isValid = true,
                onSubmit = {},
                onDismiss = {},
                showInlineOptions = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "114-medical-overview-fab", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview114MedicalOverviewFab() {
        DynamicTheme(darkTheme = true) {
            LazyListScaffold(
                horizontalPadding = 16.dp,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                floatingActionButton = {
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PreviewMedicalFabMenuItem(stringResource(R.string.add_vaccination)) { IconVaccine() }
                        PreviewMedicalFabMenuItem(stringResource(R.string.add_allergy)) { IconWarning() }
                        PreviewMedicalFabMenuItem(stringResource(R.string.add_condition)) { IconMonitorHeart() }
                        PreviewMedicalFabMenuItem(stringResource(R.string.add_lab_result)) { IconScience() }
                        PreviewMedicalFabMenuItem(stringResource(R.string.import_lab_pdf)) { IconUpload() }
                        PreviewMedicalFabMenuItem(stringResource(R.string.add_medication)) { IconMedication() }
                        ToggleFloatingActionButton(true, {}) { IconClose() }
                    }
                },
            ) {
                item { MedicalStorageNotice() }
                item { MedicalPhrPermissionCard(onRequest = {}) }
                item {
                    MedicalCategoryGroup(
                        title = stringResource(R.string.vaccinations),
                        icon = { m, c -> IconVaccine(m, c) },
                        isExpanded = false,
                        onToggle = {},
                        itemCount = 0,
                    ) {}
                }
                item {
                    MedicalCategoryGroup(
                        title = stringResource(R.string.allergies),
                        icon = { m, c -> IconWarning(m, c) },
                        isExpanded = false,
                        onToggle = {},
                        itemCount = 0,
                    ) {}
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "115-medical-expanded-sections", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview115MedicalExpandedSections() {
        DynamicTheme(darkTheme = true) {
            LazyListScaffold(
                horizontalPadding = 16.dp,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    MedicalConditionsSection(
                        entries = listOf(
                            ConditionEntry(
                                id = "c1",
                                displayName = "Seasonal rhinitis",
                                status = ConditionStatus.Active,
                                onsetAt = FIXED_PRIOR_INSTANT,
                            ),
                        ),
                        isExpanded = true,
                        onToggle = {},
                        onEdit = {},
                        onDelete = {},
                    )
                }
                item {
                    MedicalLabSection(
                        entries = listOf(
                            LabResultEntry(
                                id = "l1",
                                displayName = "Hemoglobin A1c",
                                value = 5.4,
                                unit = "%",
                                takenAt = FIXED_INSTANT,
                            ),
                        ),
                        isExpanded = true,
                        onToggle = {},
                        onEdit = {},
                        onDelete = {},
                    )
                }
                item {
                    MedicalMedicationsSection(
                        entries = listOf(
                            MedicationEntry(
                                id = "m1",
                                displayName = "Metformin",
                                strength = "500 mg",
                                status = MedicationStatus.Active,
                                startedAt = FIXED_PRIOR_INSTANT,
                            ),
                            MedicationEntry(
                                id = "m2",
                                displayName = "Amoxicillin",
                                strength = "500 mg",
                                status = MedicationStatus.Completed,
                                startedAt = FIXED_PRIOR_INSTANT,
                                endedAt = FIXED_INSTANT,
                            ),
                        ),
                        isExpanded = true,
                        onToggle = {},
                        pastExpanded = true,
                        onTogglePast = {},
                        onEdit = {},
                        onDelete = {},
                        onTakeDose = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "116-medical-about-you", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview116MedicalAboutYou() {
        DynamicTheme(darkTheme = true) {
            LazyListScaffold(
                horizontalPadding = 16.dp,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    MedicalAboutYouContent(
                        profile = HealthProfile(
                            pregnancyStatus = PregnancyStatus.Pregnant,
                            dueDate = null,
                            smokingStatus = SmokingStatus.Never,
                        ),
                        answers = emptyMap(),
                        isExpanded = true,
                        onToggle = {},
                        onPregnancyClick = {},
                        onDueDateClick = {},
                        onSmokingClick = {},
                        onSocialClick = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "117-medical-delete-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview117MedicalDeleteDialog() {
        DynamicTheme(darkTheme = true) {
            MedicalDeleteConfirmDialog(
                displayName = "Influenza vaccine",
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "118-smoking-status-localized", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview118SmokingStatusLocalized() {
        DynamicTheme(darkTheme = true) {
            AboutYouOptionDialog(
                title = stringResource(R.string.about_you_smoking_question),
                options = listOf(
                    stringResource(R.string.answer_unknown),
                    stringResource(R.string.smoking_never),
                    stringResource(R.string.smoking_former),
                    stringResource(R.string.smoking_current),
                ),
                selectedIndex = 1,
                onPick = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "119-social-drugs-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview119SocialDrugsDialog() {
        DynamicTheme(darkTheme = true) {
            AnswerPickerDialog(
                question = SocialHistoryQuestions.DRUGS,
                selected = null,
                onPick = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "120-social-housing-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview120SocialHousingDialog() {
        DynamicTheme(darkTheme = true) {
            AnswerPickerDialog(
                question = SocialHistoryQuestions.HOUSING,
                selected = null,
                onPick = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "121-social-food-worried-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview121SocialFoodWorriedDialog() {
        DynamicTheme(darkTheme = true) {
            AnswerPickerDialog(
                question = SocialHistoryQuestions.FOOD_WORRIED,
                selected = null,
                onPick = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "122-social-food-ran-out-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview122SocialFoodRanOutDialog() {
        DynamicTheme(darkTheme = true) {
            AnswerPickerDialog(
                question = SocialHistoryQuestions.FOOD_RAN_OUT,
                selected = null,
                onPick = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "123-social-transport-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview123SocialTransportDialog() {
        DynamicTheme(darkTheme = true) {
            AnswerPickerDialog(
                question = SocialHistoryQuestions.TRANSPORT,
                selected = null,
                onPick = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "124-add-vaccination-top", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview124AddVaccinationTop() {
        DynamicTheme(darkTheme = true) {
            AddVaccinationContent(
                draft = MedicalViewModel.VaccinationDraft(occurredOn = TODAY),
                onBack = {},
                onSave = {},
                onPickVaccine = {},
                onPickDate = {},
                onEdit = {},
                onAttachFile = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "125-edit-vaccination-bottom", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview125EditVaccinationBottom() {
        DynamicTheme(darkTheme = true) {
            val untitled = stringResource(R.string.attachment_untitled)
            val removeLabel = stringResource(R.string.a11y_remove_attachment, untitled)
            DetailScaffold(
                title = stringResource(R.string.edit_vaccination),
                onNavigateBack = {},
                actions = { TextButton(onClick = {}) { Text(stringResource(R.string.save)) } },
            ) {
                FormSection(title = stringResource(R.string.section_details)) {
                    LabeledTextField("0.5 mL", {}, stringResource(R.string.field_dose))
                    LabeledTextField("City Clinic", {}, stringResource(R.string.field_performer))
                    LabeledTextField("Left deltoid", {}, stringResource(R.string.field_note), singleLine = false)
                }
                FormSection(title = stringResource(R.string.section_attachments)) {
                    OutlinedCard {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = 12.dp),
                        ) {
                            Text(
                                untitled,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            IconButton(
                                onClick = {},
                                modifier = Modifier.semantics { contentDescription = removeLabel },
                            ) { IconClose() }
                        }
                    }
                    Button(onClick = {}) {
                        IconAttachment()
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.attach_file))
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "126-add-medication-top", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview126AddMedicationTop() {
        DynamicTheme(darkTheme = true) {
            AddMedicationContent(
                draft = MedicalViewModel.MedicationDraft(
                    startedOn = TODAY,
                    anchorDate = TODAY,
                    status = MedicationStatus.Active,
                    plannedEndDate = null,
                ),
                onBack = {},
                onSave = {},
                onEdit = {},
                onPickIngredient = {},
                onPickProduct = {},
                onPickStartDate = {},
                onPickPlannedEndDate = {},
                onPickEndDate = {},
                onPickTime = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "127-edit-medication-completed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview127EditMedicationCompleted() {
        DynamicTheme(darkTheme = true) {
            AddMedicationContent(
                draft = MedicalViewModel.MedicationDraft(
                    editingId = "med-1",
                    ingredient = "Amoxicillin",
                    strength = "500 mg",
                    doseForm = "Capsule",
                    status = MedicationStatus.Completed,
                    startedOn = LocalDate(2026, 1, 5),
                    endedOn = TODAY,
                    anchorDate = LocalDate(2026, 1, 5),
                    dosage = "1 capsule twice daily",
                    note = "With meals",
                ),
                onBack = {},
                onSave = {},
                onEdit = {},
                onPickIngredient = {},
                onPickProduct = {},
                onPickStartDate = {},
                onPickPlannedEndDate = {},
                onPickEndDate = {},
                onPickTime = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "128-medication-stopped-and-reminders", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview128MedicationStoppedAndReminders() {
        val draft = MedicalViewModel.MedicationDraft(
            editingId = "med-1",
            ingredient = "Metformin",
            status = MedicationStatus.Stopped,
            startedOn = TODAY,
            anchorDate = TODAY,
            plannedEndDate = TODAY,
            repeatUnit = RepeatUnit.Daily,
            interval = 2,
            remindersEnabled = true,
        )
        DynamicTheme(darkTheme = true) {
            DetailScaffold(
                title = stringResource(R.string.edit_medication),
                onNavigateBack = {},
            ) {
                val statusLabels = MedicationStatus.entries.associateWith {
                    stringResource(it.selectorLabelRes())
                }
                SettingsExposedSelectRow(
                    label = stringResource(R.string.field_status),
                    selected = MedicationStatus.Stopped,
                    options = MedicationStatus.entries,
                    itemLabel = { statusLabels.getValue(it) },
                    onSelect = {},
                )
                PickerField(
                    label = stringResource(R.string.field_planned_end),
                    value = medicalDateString(TODAY.toInstant()),
                    placeholder = stringResource(R.string.no_end_date),
                    onClick = {},
                    onClear = {},
                )
                FormSection(title = stringResource(R.string.section_dosage_timing)) {
                    DosageTimingSection(draft = draft, onEdit = {}, onPickTime = {})
                }
                FormSection(title = stringResource(R.string.section_reminders)) {
                    ReminderToggleSection(
                        draft = draft,
                        onEdit = {},
                        canUseFullScreenOverride = false,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "129-medication-timing-weekly", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview129MedicationTimingWeekly() {
        val draft = MedicalViewModel.MedicationDraft(
            startedOn = TODAY,
            anchorDate = TODAY,
            repeatUnit = RepeatUnit.Weekly,
            interval = 1,
            daysOfWeek = 0b0101010,
        )
        DynamicTheme(darkTheme = true) {
            DetailScaffold(
                title = stringResource(R.string.add_medication),
                onNavigateBack = {},
            ) {
                FormSection(title = stringResource(R.string.section_dosage_timing)) {
                    DosageTimingSection(draft = draft, onEdit = {}, onPickTime = {})
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "130-add-allergy-medication", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview130AddAllergyMedication() {
        DynamicTheme(darkTheme = true) {
            AddAllergyContent(
                draft = MedicalViewModel.AllergyDraft(
                    category = AllergyCategory.Medication,
                    criticality = AllergyCriticality.Low,
                    onsetOn = null,
                ),
                onBack = {},
                onSave = {},
                onEdit = {},
                onPickAllergen = {},
                onPickOnsetDate = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "131-edit-allergy-food", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview131EditAllergyFood() {
        DynamicTheme(darkTheme = true) {
            AddAllergyContent(
                draft = MedicalViewModel.AllergyDraft(
                    editingId = "a1",
                    displayName = "Peanuts",
                    category = AllergyCategory.Food,
                    criticality = AllergyCriticality.High,
                    reaction = "Hives",
                    onsetOn = TODAY,
                ),
                onBack = {},
                onSave = {},
                onEdit = {},
                onPickAllergen = {},
                onPickOnsetDate = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "132-allergy-env-biologic", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview132AllergyEnvBiologic() {
        DynamicTheme(darkTheme = true) {
            DetailScaffold(title = stringResource(R.string.edit_allergy), onNavigateBack = {}) {
                val categoryLabels = AllergyCategory.entries.associateWith {
                    stringResource(it.labelRes())
                }
                FormSection(title = stringResource(R.string.section_what)) {
                    SettingsExposedSelectRow(
                        label = stringResource(R.string.field_allergy_category),
                        selected = AllergyCategory.Environment,
                        options = AllergyCategory.entries,
                        itemLabel = { categoryLabels.getValue(it) },
                        onSelect = {},
                    )
                    SettingsExposedSelectRow(
                        label = stringResource(R.string.field_allergy_category),
                        selected = AllergyCategory.Biologic,
                        options = AllergyCategory.entries,
                        itemLabel = { categoryLabels.getValue(it) },
                        onSelect = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "133-add-condition-recurrence", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview133AddConditionRecurrence() {
        DynamicTheme(darkTheme = true) {
            AddConditionContent(
                draft = MedicalViewModel.ConditionDraft(
                    status = ConditionStatus.Recurrence,
                    onsetOn = TODAY,
                ),
                onBack = {},
                onSave = {},
                onEdit = {},
                onPickCondition = {},
                onPickOnsetDate = {},
                onPickResolvedDate = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "134-edit-condition-resolved", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview134EditConditionResolved() {
        DynamicTheme(darkTheme = true) {
            AddConditionContent(
                draft = MedicalViewModel.ConditionDraft(
                    editingId = "c1",
                    displayName = "Sinusitis",
                    status = ConditionStatus.Resolved,
                    onsetOn = LocalDate(2025, 11, 10),
                    resolvedOn = null,
                ),
                onBack = {},
                onSave = {},
                onEdit = {},
                onPickCondition = {},
                onPickOnsetDate = {},
                onPickResolvedDate = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "135-condition-remission", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview135ConditionRemission() {
        DynamicTheme(darkTheme = true) {
            AddConditionContent(
                draft = MedicalViewModel.ConditionDraft(
                    editingId = "c2",
                    displayName = "Asthma",
                    status = ConditionStatus.Remission,
                    onsetOn = LocalDate(2025, 11, 10),
                ),
                onBack = {},
                onSave = {},
                onEdit = {},
                onPickCondition = {},
                onPickOnsetDate = {},
                onPickResolvedDate = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "136-add-lab-result", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview136AddLabResult() {
        DynamicTheme(darkTheme = true) {
            AddLabResultContent(
                draft = MedicalViewModel.LabResultDraft(
                    takenOn = TODAY,
                    value = "5.4",
                    unit = "%",
                    referenceLow = "4.0",
                    referenceHigh = "5.6",
                ),
                documents = emptyList(),
                onBack = {},
                onSave = {},
                onEdit = {},
                onPickLabTest = {},
                onPickTakenDate = {},
                onViewPdf = { _, _ -> },
                onDeletePdf = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "137-edit-lab-result-pdf", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview137EditLabResultPdf() {
        val doc = LabDocument(
            id = "doc-1",
            fileName = "labs.pdf",
            displayName = "Annual blood panel.pdf",
            sizeBytes = 128_000L,
            pageCount = 2,
            importedAt = FIXED_INSTANT,
        )
        DynamicTheme(darkTheme = true) {
            DetailScaffold(
                title = stringResource(R.string.edit_lab_result),
                onNavigateBack = {},
                actions = { TextButton(onClick = {}) { Text(stringResource(R.string.save)) } },
            ) {
                FormSection(title = stringResource(R.string.lab_import_source_pdf)) {
                    Text(doc.displayName)
                    Text(stringResource(R.string.lab_import_from_pdf, 1))
                    Button(onClick = {}) { Text(stringResource(R.string.lab_import_view_pdf)) }
                    TextButton(onClick = {}) { Text(stringResource(R.string.lab_import_delete_pdf)) }
                }
                FormSection(title = stringResource(R.string.lab_import_source_pdf)) {
                    Text(stringResource(R.string.lab_import_pdf_gone))
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "138-lab-import-review", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview138LabImportReview() {
        DynamicTheme(darkTheme = true) {
            LabImportReviewContent(
                state = MedicalViewModel.LabImportState(
                    phase = MedicalViewModel.LabImportPhase.Review,
                    displayName = "Annual blood panel.pdf",
                    results = listOf(
                        ExtractedLabResult(
                            name = "Hemoglobin A1c",
                            value = 5.4,
                            valueText = null,
                            unit = "%",
                            referenceLow = 4.0,
                            referenceHigh = 5.6,
                            date = null,
                            panel = null,
                            page = 1,
                        ),
                        ExtractedLabResult(
                            name = "Vitamin D, 25-Hydroxy",
                            value = 38.0,
                            valueText = null,
                            unit = "ng/mL",
                            referenceLow = 30.0,
                            referenceHigh = 100.0,
                            date = TODAY,
                            panel = "Metabolic",
                            page = 2,
                        ),
                    ),
                    matchedNames = setOf("hemoglobin a1c"),
                ),
                onBack = {},
                onConfirm = {},
                onRemove = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "139-catalog-picker-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview139CatalogPickerStates() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = "",
                search = ScaffoldSearch(
                    query = "",
                    onQueryChange = {},
                    placeholder = stringResource(R.string.search),
                ),
                onNavigateBack = {},
            ) { padding ->
                Column(Modifier.padding(padding)) {
                    Text(
                        stringResource(R.string.preparing_medication_catalog),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    Text(
                        stringResource(R.string.medication_catalog_absent),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    Text(
                        stringResource(R.string.no_matches),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                    ListItem(
                        headlineContent = { Text("Smallpox") },
                        supportingContent = { Text("Vaccinia (smallpox) vaccine") },
                        overlineContent = { Text(stringResource(R.string.cvx_retired)) },
                        trailingContent = { Text("75", style = MaterialTheme.typography.labelMedium) },
                    )
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.use_typed_name, "Vitamin D3")) },
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "140-medical-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview140MedicalSnackbars() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.nav_medical)) { padding ->
                Column(
                    modifier = Modifier
                        .padding(padding)
                        .padding(16.dp)
                        .fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
                ) {
                    Snackbar { Text(stringResource(R.string.lab_import_working)) }
                    Snackbar { Text(stringResource(R.string.picker_unavailable)) }
                    Snackbar { Text(stringResource(R.string.phr_permission_unavailable)) }
                    Snackbar { Text(stringResource(R.string.full_screen_intent_settings_unavailable)) }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "141-today-all", device = EXPANDED, group = "translate", showSystemUi = true)
    @Composable
    fun Preview141TodayAll() {
        DynamicTheme(darkTheme = true) {
            TodayScreen(
                state = TodayUiState(showAllMetrics = true),
                actions = TodayActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "142-today-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview142TodayEmpty() {
        DynamicTheme(darkTheme = true) {
            TodayScreen(
                state = TodayUiState(showAllMetrics = false),
                actions = TodayActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "143-external-log-meal-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview143ExternalLogMealDialog() {
        DynamicTheme(darkTheme = true) {
            com.vayunmathur.health.ui.dialogs.ExternalLogMealDialogContent(
                payload = com.vayunmathur.library.intents.health.LogMealContract.Payload(
                    title = "Lemon Herb Salmon",
                    servings = 2.0,
                    caloriesKcal = 640.0,
                    proteinGrams = 56.0,
                    carbsGrams = 12.0,
                    fatGrams = 38.0,
                    fiberGrams = 3.0,
                    sugarGrams = 2.0,
                    sodiumMg = 540.0,
                    mealType = com.vayunmathur.library.intents.health.LogMealContract.MealType.DINNER,
                ),
                onConfirm = { _, _ -> },
                onDismiss = {},
            )
        }
    }
}
