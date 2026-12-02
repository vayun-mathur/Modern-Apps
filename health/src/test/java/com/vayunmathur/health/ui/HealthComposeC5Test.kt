package com.vayunmathur.health.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.health.Route
import com.vayunmathur.health.data.HealthDatabase
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.RepeatUnit
import com.vayunmathur.health.platform.MedicalViewModel
import com.vayunmathur.health.ui.components.DosageTimingSection
import com.vayunmathur.health.ui.components.ReminderToggleSection
import com.vayunmathur.health.data.FoodDatabase
import com.vayunmathur.health.platform.HealthViewModel
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.databases
import com.vayunmathur.testsupport.awaitSemantics
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * C5 Compose branches: every catalog picker's typed-name choice, the
 * vaccine list from the bundled CVX asset, the reminder schedule editor,
 * and the food-database card's failure state.
 */
@RunWith(RobolectricTestRunner::class)
class HealthComposeC5Test {

    @get:Rule val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Application>()

    @BeforeTest
    fun setup() {
        com.vayunmathur.health.data.ReferenceCatalog.init(context)
        synchronized(databases) {
            if (databases[HealthDatabase::class] == null) {
                databases[HealthDatabase::class] = Room
                    .inMemoryDatabaseBuilder(context, HealthDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            }
        }
    }

    private fun repository(): HealthRepository = HealthRepository.get(context)
    private fun medical(): MedicalViewModel = MedicalViewModel(context, repository())
    private fun stack() = NavBackStack<Route>(arrayOf(Route.Today))

    @Test
    fun catalogPicker_vaccineList_showsBundledVaccines() {
        val vm = medical()
        val s = stack()
        rule.setContent {
            CatalogPickerPage(s, vm, Route.CatalogPicker(kind = CatalogKind.Vaccine))
        }
        // The CVX asset ships with the app, so the unfiltered list is real
        // (loaded on IO, hence the wait rather than a plain idle).
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("Adenovirus", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithText("Adenovirus", substring = true)[0].assertExists()
    }

    @Test
    fun catalogPicker_typedIngredient_clearsStaleStrength() {
        val vm = medical()
        vm.editMedicationDraft { it.copy(ingredient = "old", rxcui = "123", strength = "500 MG", doseForm = "Tablet") }
        val s = stack()
        rule.setContent {
            CatalogPickerPage(s, vm, Route.CatalogPicker(kind = CatalogKind.MedicationIngredient))
        }
        typeAndChooseTyped("Zebra Drug Xyz")
        assertEquals("Zebra Drug Xyz", vm.medicationDraft.value.ingredient)
        assertEquals(null, vm.medicationDraft.value.rxcui)
        assertEquals(null, vm.medicationDraft.value.strength)
    }

    @Test
    fun catalogPicker_typedAllergen_writesDraft() {
        val vm = medical()
        val s = stack()
        rule.setContent {
            CatalogPickerPage(s, vm, Route.CatalogPicker(kind = CatalogKind.Allergen))
        }
        typeAndChooseTyped("Zebra Nut Xyz")
        assertEquals("Zebra Nut Xyz", vm.allergyDraft.value.displayName)
        assertEquals(null, vm.allergyDraft.value.rxcui)
    }

    @Test
    fun catalogPicker_typedCondition_writesDraft() {
        val vm = medical()
        val s = stack()
        rule.setContent {
            CatalogPickerPage(s, vm, Route.CatalogPicker(kind = CatalogKind.Condition))
        }
        typeAndChooseTyped("Zebra Syndrome Xyz")
        assertEquals("Zebra Syndrome Xyz", vm.conditionDraft.value.displayName)
        assertEquals(null, vm.conditionDraft.value.icd10Code)
    }

    @Test
    fun catalogPicker_typedLab_keepsEnteredUnit() {
        val vm = medical()
        vm.editLabDraft { it.copy(unit = "mg/dL") }
        val s = stack()
        rule.setContent {
            CatalogPickerPage(s, vm, Route.CatalogPicker(kind = CatalogKind.LabTest))
        }
        typeAndChooseTyped("Zebra Panel Xyz")
        assertEquals("Zebra Panel Xyz", vm.labDraft.value.displayName)
        assertEquals("mg/dL", vm.labDraft.value.unit)
    }

    @Test
    fun catalogPicker_typedProduct_writesStrength() {
        val vm = medical()
        val s = stack()
        rule.setContent {
            CatalogPickerPage(
                s, vm,
                Route.CatalogPicker(kind = CatalogKind.MedicationProduct, ingredient = "amoxicillin"),
            )
        }
        typeAndChooseTyped("999 MG Xyz")
        assertEquals("999 MG Xyz", vm.medicationDraft.value.strength)
        assertEquals(null, vm.medicationDraft.value.rxcui)
    }

    @Test
    fun catalogPicker_typedVaccine_writesDraft() {
        val vm = medical()
        val s = stack()
        rule.setContent {
            CatalogPickerPage(s, vm, Route.CatalogPicker(kind = CatalogKind.Vaccine))
        }
        typeAndChooseTyped("Zebra Vaccine Xyz")
        assertEquals("Zebra Vaccine Xyz", vm.vaccinationDraft.value.displayName)
        assertEquals(null, vm.vaccinationDraft.value.cvxCode)
    }

    /** Types [text] into the picker's search bar, then taps the typed-name row. */
    private fun typeAndChooseTyped(text: String) {
        val target = rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0]
        target.performTextClearance()
        target.performTextInput(text)
        // Wait for the settled search, not for idle: the 180ms debounce and
        // the catalogue search (on Dispatchers.IO) must both have applied
        // before the typed row is looked for. `waitForIdle` alone returns
        // while that IO coroutine is still suspended, leaving the typed row
        // after the full unfiltered list (e.g. ~250 vaccines), where the
        // LazyColumn has not merged it into the visible semantics tree and
        // `performScrollTo` on it fails under suite load. "Nothing matches"
        // is the production screen's own terminal signal for that state: it
        // is shown only once `settledQuery` is non-blank and the settled
        // results are empty, which these nonsense names guarantee.
        rule.awaitSemantics("settled search for typed name $text") {
            rule.onAllNodesWithText("Nothing matches that search").fetchSemanticsNodes().isNotEmpty()
        }
        // Scroll via the container, as elsewhere in this module: a lazy row
        // cannot scroll itself into existence before it is composed.
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Use \u201c$text\u201d"))
        rule.onNodeWithText("Use \u201c$text\u201d").performClick()
        rule.waitForIdle()
    }

    @Test
    fun dosageTiming_weeklySchedule_editsIntervalDaysAndTimes() {
        var draft = MedicalViewModel.MedicationDraft(
            remindersEnabled = true,
            times = listOf(9 * 3600, 21 * 3600),
            repeatUnit = RepeatUnit.Weekly,
            interval = 2,
            daysOfWeek = 0b0000011,
        )
        val pickedTimes = mutableListOf<Int>()
        rule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ReminderToggleSection(
                    draft = draft,
                    onEdit = { transform -> draft = transform(draft) },
                )
                DosageTimingSection(
                    draft = draft,
                    onEdit = { transform -> draft = transform(draft) },
                    onPickTime = { pickedTimes += it },
                )
            }
        }
        rule.onNodeWithText("Remind me", substring = true).assertIsDisplayed()
        // Dosage timing has no reminder end date of its own any more.
        rule.onNodeWithText("Until", substring = true).assertDoesNotExist()
        rule.onNodeWithText("On these days").performScrollTo().assertExists()
        // Interval field: it currently shows "2"; replace it with 3.
        val intervalField = rule.onNode(
            androidx.compose.ui.test.hasSetTextAction() and
                androidx.compose.ui.test.hasText("2"),
        )
        intervalField.performTextReplacement("3")
        rule.runOnIdle { assertEquals(3, draft.interval) }
        // Toggling a day flips its bit (Sunday starts selected: bit 0 set).
        rule.onAllNodesWithText("S")[0].performScrollTo().performClick()
        rule.runOnIdle { assertEquals(0, draft.daysOfWeek and 1) }
        assertTrue(pickedTimes.isEmpty())
    }

}
