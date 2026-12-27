package com.vayunmathur.health

import com.vayunmathur.library.util.NavKey
import com.vayunmathur.health.ui.HealthMetricConfig
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.Serializable

// SCREENSHOT COVERAGE EXCEPTION: Medical: medical page reads MedicalViewModel record flows and Health Connect/PHR state; no stateless slice for Layoutlib
// SCREENSHOT COVERAGE EXCEPTION: EditVaccination: form edits a MedicalViewModel draft loaded from Room/Health Connect; no stateless slice for Layoutlib
// SCREENSHOT COVERAGE EXCEPTION: EditMedication: form edits a MedicalViewModel draft loaded from Room/Health Connect; no stateless slice for Layoutlib
// SCREENSHOT COVERAGE EXCEPTION: EditAllergy: form edits a MedicalViewModel draft loaded from Room/Health Connect; no stateless slice for Layoutlib
// SCREENSHOT COVERAGE EXCEPTION: EditCondition: form edits a MedicalViewModel draft loaded from Room/Health Connect; no stateless slice for Layoutlib
// SCREENSHOT COVERAGE EXCEPTION: EditLabResult: form edits a MedicalViewModel draft loaded from Room/Health Connect; no stateless slice for Layoutlib
// SCREENSHOT COVERAGE EXCEPTION: CatalogPicker: picker searches MedicalViewModel catalog flows (CVX/RxNorm/LOINC) and writes the draft; no stateless slice for Layoutlib
// SCREENSHOT COVERAGE EXCEPTION: LabImportReview: review reads MedicalViewModel PDF-import state; no stateless slice for Layoutlib
// SCREENSHOT COVERAGE EXCEPTION: LogMealDialog: dialog lists ViewModel recipe/ingredient flows and logs through the ViewModel; no stateless slice for Layoutlib
// SCREENSHOT COVERAGE EXCEPTION: AddIngredientDialog: dialog searches the bundled food database and remote API through the ViewModel; no stateless slice for Layoutlib
/** Contract for route. */
@Serializable
sealed interface Route: NavKey {
    /** Startup placeholder shown while initial Today, Nutrition, and Body metrics load. */
    @Serializable
    data object Loading: Route

    /** Singleton holding today state and operations. */
    @Serializable
    data object Today: Route

    /** Singleton holding body state and operations. */
    @Serializable
    data object Body: Route

    /** Singleton holding nutrition details state and operations. */
    @Serializable
    data object NutritionDetails: Route

    /** Singleton holding nutrition full breakdown state and operations. */
    @Serializable
    data object NutritionFullBreakdown: Route

    /** The Recipes sibling of recipe management; swipe/tab switches to [Ingredients]. */
    @Serializable
    data object Recipes: Route

    /** The Ingredients sibling of recipe management; swipe/tab switches to [Recipes]. */
    @Serializable
    data object Ingredients: Route

    /** Immutable value describing recipe editor; carries recipeId. */
    @Serializable
    data class RecipeEditor(val recipeId: String? = null): Route

    /** Immutable value describing bar chart details; carries healthMetric. */
    @Serializable
    data class BarChartDetails(val healthMetric: HealthMetricConfig): Route

    /** Singleton holding sleep details state and operations. */
    @Serializable
    data object SleepDetails: Route

    /** Singleton holding exercise details state and operations. */
    @Serializable
    data object ExerciseDetails: Route

    /** Singleton holding medical state and operations. */
    @Serializable
    data object Medical: Route

    /** The vaccination form. A null [id] adds a new record; otherwise it edits that one. */
    @Serializable
    data class EditVaccination(val id: String? = null): Route

    /** The medication form. A null [id] adds a new record; otherwise it edits that one. */
    @Serializable
    data class EditMedication(val id: String? = null): Route

    /** The allergy form. A null [id] adds a new record; otherwise it edits that one. */
    @Serializable
    data class EditAllergy(val id: String? = null): Route

    /** The condition form. A null [id] adds a new record; otherwise it edits that one. */
    @Serializable
    data class EditCondition(val id: String? = null): Route

    /** The lab result form. A null [id] adds a new record; otherwise it edits that one. */
    @Serializable
    data class EditLabResult(val id: String? = null): Route

    /** Review of PDF-extracted lab results; nothing is written until confirmed there. */
    @Serializable
    data object LabImportReview: Route

    /**
     * The searchable reference-data picker. [ingredient] narrows
     * [com.vayunmathur.health.ui.CatalogKind.MedicationProduct] to one drug and is unused otherwise.
     *
     * Carries no result key: the picker writes straight into the ViewModel's draft, because this is
     * a full-screen destination and the form underneath is not composed while it is open.
     */
    @Serializable
    data class CatalogPicker(
        val kind: com.vayunmathur.health.ui.CatalogKind,
        val ingredient: String? = null,
    ): Route

    /**
     * The shared date picker, hosted here so the medical forms can reach it.
     *
     * [allowClear] adds a Clear button and changes the result type to `DateSelection`; set it for
     * any field that is allowed to have no date.
     */
    @Serializable
    data class MedicalDatePicker(
        val key: String,
        val initialDate: LocalDate,
        val allowClear: Boolean = false,
    ): Route

    /** The shared time picker, for dose reminder times. */
    @Serializable
    data class MedicalTimePicker(val key: String, val initialTime: LocalTime): Route

    /** Dialog destination for logging one body-composition metric. */
    @Serializable
    data class LogBodyMetricDialog(val config: HealthMetricConfig): Route

    /** Dialog destination for logging hydration. */
    @Serializable
    data object LogHydrationDialog: Route

    /** Dialog destination for logging a meal. */
    @Serializable
    data object LogMealDialog: Route

    /** Dialog destination for answering the social-history question with this LOINC code. */
    @Serializable
    data class SocialHistoryAnswerDialog(val loinc: String): Route

    /** Dialog destination for picking the pregnancy status. */
    @Serializable
    data object PregnancyStatusDialog: Route

    /** Dialog destination for picking the smoking status. */
    @Serializable
    data object SmokingStatusDialog: Route

    /** Dialog destination for searching an ingredient to add to the managed ingredients list. */
    @Serializable
    data object AddIngredientDialog: Route

    /** Dialog destination for renaming the managed ingredient with this id. */
    @Serializable
    data class RenameIngredientDialog(val ingredientId: String): Route

    /** Dialog destination pre-filled from an incoming cross-app `ACTION_LOG_MEAL` intent. */
    @Serializable
    data class ExternalLogMealDialog(
        val title: String,
        val servings: Double,
        val caloriesKcal: Double,
        val proteinGrams: Double,
        val carbsGrams: Double,
        val fatGrams: Double,
        val fiberGrams: Double,
        val sugarGrams: Double,
        val sodiumMg: Double,
        val mealTypeWire: String,
    ): Route
}
