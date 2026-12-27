package com.vayunmathur.health.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.vayunmathur.health.R
import com.vayunmathur.health.Route
import com.vayunmathur.health.platform.HealthViewModel
import com.vayunmathur.health.platform.MedicalViewModel
import com.vayunmathur.health.platform.clearSocialHistoryAnswer
import com.vayunmathur.health.platform.setPregnancyStatus
import com.vayunmathur.health.platform.setSmokingStatus
import com.vayunmathur.health.platform.setSocialHistoryAnswer
import com.vayunmathur.health.platform.toLocalDate
import com.vayunmathur.library.ui.IconBodySystem
import com.vayunmathur.library.ui.IconFavorite
import com.vayunmathur.library.ui.IconFire
import com.vayunmathur.library.ui.IconMedicalServices
import com.vayunmathur.library.ui.dialog.DatePickerDialog
import com.vayunmathur.library.ui.dialog.TimePickerDialogContent
import com.vayunmathur.library.util.BottomBarItem
import com.vayunmathur.library.util.BottomNavBar
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage

/** The four sibling tabs along the bottom of the health host. */
@Composable
internal fun HealthBottomBar(backStack: NavBackStack<Route>) {
    val currentPage = backStack.last().let { if (it == Route.Loading) Route.Today else it }
    BottomNavBar(
        backStack = backStack,
        pages = listOf(
            BottomBarItem(
                stringResource(R.string.nav_today),
                Route.Today,
            ) { IconFavorite() },
            BottomBarItem(
                stringResource(R.string.nav_nutrition),
                Route.NutritionDetails,
            ) { IconFire() },
            BottomBarItem(
                stringResource(R.string.nav_body),
                Route.Body,
            ) { IconBodySystem() },
            BottomBarItem(
                stringResource(R.string.nav_medical),
                Route.Medical,
            ) { IconMedicalServices() },
        ),
        currentPage = currentPage,
    )
}

/** Fitness and nutrition destinations. */
internal fun EntryProviderScope<Route>.fitnessEntries(
    backStack: NavBackStack<Route>,
    viewModel: HealthViewModel,
) {
    entry<Route.Loading>(metadata = LoadingPage()) {
        HealthLoadingScreen()
    }
    entry<Route.Today>(metadata = SiblingPage()) {
        TodayPage(backStack, viewModel)
    }
    entry<Route.Body>(metadata = SiblingPage()) {
        BodyPage(backStack, viewModel)
    }
    entry<Route.NutritionDetails>(metadata = SiblingPage()) {
        NutritionPage(backStack, viewModel)
    }
    entry<Route.NutritionFullBreakdown> {
        NutritionDetailsPage(backStack, viewModel)
    }
    entry<Route.Recipes>(metadata = SiblingPage()) {
        RecipesPage(backStack, viewModel)
    }
    entry<Route.Ingredients>(metadata = SiblingPage()) {
        IngredientsPage(backStack, viewModel)
    }
    entry<Route.RecipeEditor> {
        RecipeEditorPage(backStack, viewModel, it.recipeId)
    }
    entry<Route.BarChartDetails>(metadata = MorphPage()) {
        BarChartDetails(backStack, viewModel, it.healthMetric)
    }
    entry<Route.SleepDetails>(metadata = MorphPage()) {
        SleepDetailsPage(backStack, viewModel)
    }
    entry<Route.ExerciseDetails>(metadata = MorphPage()) {
        ExerciseDetailsPage(backStack, viewModel)
    }
    entry<Route.LogBodyMetricDialog>(metadata = DialogPage()) {
        LogBodyMetricDialog(viewModel = viewModel, config = it.config, onDismiss = { backStack.pop() })
    }
    entry<Route.LogHydrationDialog>(metadata = DialogPage()) {
        LogHydrationDialog(viewModel = viewModel, initialTime = null, onDismiss = { backStack.pop() })
    }
    entry<Route.LogMealDialog>(metadata = DialogPage()) {
        LogMealDialog(viewModel = viewModel, initialTime = null, onDismiss = { backStack.pop() })
    }
    entry<Route.ExternalLogMealDialog>(metadata = DialogPage()) { route ->
        val payload = com.vayunmathur.library.intents.health.LogMealContract.Payload(
            title = route.title,
            servings = route.servings,
            caloriesKcal = route.caloriesKcal,
            proteinGrams = route.proteinGrams,
            carbsGrams = route.carbsGrams,
            fatGrams = route.fatGrams,
            fiberGrams = route.fiberGrams,
            sugarGrams = route.sugarGrams,
            sodiumMg = route.sodiumMg,
            mealType = com.vayunmathur.library.intents.health.LogMealContract.MealType.fromWireValue(
                route.mealTypeWire,
            ),
        )
        com.vayunmathur.health.ui.dialogs.ExternalLogMealDialogContent(
            payload = payload,
            onConfirm = { servings, mealType ->
                viewModel.logExternalMeal(payload, servings, mealType)
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.AddIngredientDialog>(metadata = DialogPage()) {
        IngredientSearchDialog(
            viewModel = viewModel,
            onDismiss = { backStack.pop() },
            onIngredientSelected = { ingredient ->
                viewModel.insertIngredient(ingredient)
                backStack.pop()
            },
        )
    }
    entry<Route.RenameIngredientDialog>(metadata = DialogPage()) { route ->
        val ingredients by viewModel.allIngredients.collectAsState(emptyList())
        val ingredient = ingredients.firstOrNull { it.id == route.ingredientId }
        if (ingredient != null) {
            var customName by rememberSaveable(ingredient.id) { mutableStateOf(ingredient.customName ?: "") }
            com.vayunmathur.health.ui.dialogs.RenameIngredientDialogContent(
                originalName = ingredient.originalName,
                customName = customName,
                onCustomNameChange = { customName = it },
                onConfirm = {
                    viewModel.updateIngredient(ingredient.copy(customName = customName.trim().ifBlank { null }))
                    backStack.pop()
                },
                onDismiss = { backStack.pop() },
            )
        }
    }
}

/** Medical records destinations. */
internal fun EntryProviderScope<Route>.medicalEntries(
    backStack: NavBackStack<Route>,
    medicalViewModel: MedicalViewModel,
) {
    entry<Route.Medical>(metadata = SiblingPage() + ListPage()) {
        MedicalPage(backStack, medicalViewModel)
    }
    entry<Route.EditVaccination>(metadata = ListDetailPage()) {
        AddVaccinationPage(backStack, medicalViewModel)
    }
    entry<Route.EditMedication>(metadata = ListDetailPage()) {
        AddMedicationPage(backStack, medicalViewModel)
    }
    entry<Route.EditAllergy>(metadata = ListDetailPage()) {
        AddAllergyPage(backStack, medicalViewModel)
    }
    entry<Route.EditCondition>(metadata = ListDetailPage()) {
        AddConditionPage(backStack, medicalViewModel)
    }
    entry<Route.EditLabResult>(metadata = ListDetailPage()) {
        AddLabResultPage(backStack, medicalViewModel)
    }
    entry<Route.LabImportReview>(metadata = ListDetailPage()) {
        LabImportReviewPage(backStack, medicalViewModel)
    }
    entry<Route.CatalogPicker>(metadata = ListDetailPage()) {
        CatalogPickerPage(backStack, medicalViewModel, it)
    }
    entry<Route.MedicalDatePicker>(metadata = DialogPage()) {
        DatePickerDialog(backStack, it.key, it.initialDate, allowClear = it.allowClear)
    }
    entry<Route.MedicalTimePicker>(metadata = DialogPage()) {
        TimePickerDialogContent(backStack, it.key, it.initialTime)
    }
    entry<Route.SocialHistoryAnswerDialog>(metadata = DialogPage()) { route ->
        val answers by medicalViewModel.profileAnswers.collectAsState()
        val question = com.vayunmathur.health.domain.SocialHistoryQuestions.ALL
            .firstOrNull { it.loinc == route.loinc }
        if (question != null) {
            com.vayunmathur.health.ui.components.AnswerPickerDialog(
                question = question,
                selected = question.answers
                    .firstOrNull { it.code == answers[question.loinc]?.answerCode },
                onPick = { picked ->
                    if (picked == null) {
                        medicalViewModel.clearSocialHistoryAnswer(question)
                    } else {
                        medicalViewModel.setSocialHistoryAnswer(question, picked)
                    }
                    backStack.pop()
                },
                onDismiss = { backStack.pop() },
            )
        }
    }
    entry<Route.PregnancyStatusDialog>(metadata = DialogPage()) {
        val profile by medicalViewModel.profile.collectAsState()
        com.vayunmathur.health.ui.dialogs.AboutYouOptionDialog(
            title = stringResource(R.string.about_you_pregnancy_question),
            options = com.vayunmathur.health.data.PregnancyStatus.entries.map { stringResource(it.labelRes()) },
            selectedIndex = com.vayunmathur.health.data.PregnancyStatus.entries.indexOf(profile.pregnancyStatus),
            onPick = { index ->
                val picked = com.vayunmathur.health.data.PregnancyStatus.entries[index]
                medicalViewModel.setPregnancyStatus(
                    picked,
                    if (picked == com.vayunmathur.health.data.PregnancyStatus.Pregnant) {
                        profile.dueDate?.toLocalDate()
                    } else {
                        null
                    },
                )
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.SmokingStatusDialog>(metadata = DialogPage()) {
        val profile by medicalViewModel.profile.collectAsState()
        com.vayunmathur.health.ui.dialogs.AboutYouOptionDialog(
            title = stringResource(R.string.about_you_smoking_question),
            options = com.vayunmathur.health.data.SmokingStatus.entries.map { stringResource(it.labelRes()) },
            selectedIndex = com.vayunmathur.health.data.SmokingStatus.entries.indexOf(profile.smokingStatus),
            onPick = { index ->
                medicalViewModel.setSmokingStatus(com.vayunmathur.health.data.SmokingStatus.entries[index])
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
}
