package com.vayunmathur.calculator

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.calculator.data.CalculatorPrefs
import com.vayunmathur.calculator.domain.AngleMode
import com.vayunmathur.calculator.domain.Expression
import com.vayunmathur.calculator.domain.ExpressionError
import com.vayunmathur.calculator.domain.MAX_EXPRESSION_LENGTH
import com.vayunmathur.calculator.platform.CalculatorViewModel
import com.vayunmathur.calculator.platform.GraphViewport
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class DeepAuditRegressionTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        runCatching {
            androidx.work.testing.WorkManagerTestInitHelper
                .initializeTestWorkManager(app)
        }
    }

    @Test
    fun expressionParserRejectsOverlongInput() {
        val over = "1+".repeat(MAX_EXPRESSION_LENGTH / 2) + "1"
        assertTrue(over.length > MAX_EXPRESSION_LENGTH)
        assertFailsWith<ExpressionError> { Expression.parse(over) }
    }

    @Test
    fun flatAdditiveMultiplicativeAndFactorialChainsDoNotStackOverflow() {
        val addChain = "1+".repeat(900) + "1"
        assertEquals(901.0, Expression.parse(addChain).eval(), 1e-9)

        val mulChain = "1*".repeat(900) + "1"
        assertEquals(1.0, Expression.parse(mulChain).eval(), 1e-9)

        val factChain = "2" + "!".repeat(500)
        assertEquals(2.0, Expression.parse(factChain).eval(), 1e-9)
    }

    @Test
    fun graphViewportTransformedIgnoresNonFiniteOrInvalidGestures() {
        val initial = GraphViewport(centerX = 1.0, centerY = 2.0, scale = 60.0)
        assertEquals(initial, initial.transformed(100f, 100f, 10f, 10f, Float.NaN, 400f, 400f))
        assertEquals(initial, initial.transformed(100f, 100f, 10f, 10f, 0f, 400f, 400f))
        assertEquals(initial, initial.transformed(100f, 100f, Float.POSITIVE_INFINITY, 0f, 1f, 400f, 400f))
        assertEquals(initial, initial.transformed(100f, 100f, 0f, 0f, 1f, 0f, 400f))
    }

    @Test
    fun viewModelSurvivesProcessDeathViaSavedStateHandle() {
        val handle = SavedStateHandle()
        val offlineConverter =
            com.vayunmathur.calculator.platform.UnitConverterTab(app, handle) {
                throw java.io.IOException("offline (test)")
            }
        val vm1 =
            CalculatorViewModel(
                application = app,
                savedStateHandle = handle,
                converter = offlineConverter,
            )

        vm1.toggleAngleMode()
        vm1.append("d=5")
        vm1.evaluate()
        vm1.clear()
        vm1.append("d*2")
        vm1.evaluate()
        vm1.clear()
        vm1.append("sin(90)+d")

        vm1.addFunction()
        vm1.updateFunction(0L, "cos(x)")
        vm1.togglePolar(1L)
        vm1.updateFunction(1L, "2*sin(theta)")
        vm1.toggleFunction(1L)
        vm1.setViewport(GraphViewport(centerX = 3.5, centerY = -1.25, scale = 120.0))

        vm1.selectCategory(1) // Mass
        vm1.setConverterInput("42.5")

        // Simulate process death by constructing a fresh ViewModel with the same SavedStateHandle.
        val vm2 =
            CalculatorViewModel(
                application = app,
                savedStateHandle = handle,
                converter =
                    com.vayunmathur.calculator.platform.UnitConverterTab(app, handle) {
                        throw java.io.IOException("offline (test)")
                    },
            )

        assertEquals(AngleMode.DEGREES, vm2.angleMode)
        assertEquals("sin(90)+d", vm2.calculatorUiState.input)
        assertEquals("6", vm2.calculatorUiState.preview)
        assertEquals(2, vm2.calculatorUiState.history.size)
        assertEquals(mapOf("d" to "5"), vm2.calculatorUiState.variables)

        assertEquals(2, vm2.graphUiState.functions.size)
        assertEquals("cos(x)", vm2.graphUiState.functions[0].text)
        assertEquals("2*sin(theta)", vm2.graphUiState.functions[1].text)
        assertTrue(vm2.graphUiState.functions[1].polar)
        assertFalse(vm2.graphUiState.functions[1].enabled)
        assertEquals(GraphViewport(3.5, -1.25, 120.0), vm2.graphUiState.viewport)

        assertEquals(1, vm2.unitConverterUiState.selectedCategoryIndex)
        assertEquals("42.5", vm2.unitConverterUiState.inputText)
    }

    @Test
    fun calculatorPrefsKeyNamesAndFallbackDefaultsAreStable() {
        assertEquals("calculator_units_category", CalculatorPrefs.KEY_UNITS_CATEGORY)
        assertEquals("calculator_scientific_expanded", CalculatorPrefs.KEY_SCIENTIFIC_EXPANDED)
        assertEquals("calculator_units_from_Mass", CalculatorPrefs.unitsFromKey("Mass"))
        assertEquals("calculator_units_to_Mass", CalculatorPrefs.unitsToKey("Mass"))
        val prefs = CalculatorPrefs(app)
        // Missing category returns null rather than throwing.
        assertEquals(null, prefs.getRememberedUnits("NonExistentCategory"))
        assertFalse(prefs.getScientificExpanded())
    }

    @Test
    fun keypadModeDefaultsToSimpleAndPersistsAcrossRecreationAndRelaunch() {
        val prefs = CalculatorPrefs(app)
        val offlineConverter = { handle: SavedStateHandle? ->
            com.vayunmathur.calculator.platform.UnitConverterTab(app, handle) {
                throw java.io.IOException("offline (test)")
            }
        }
        try {
            kotlinx.coroutines.runBlocking { prefs.setScientificExpanded(false) }

            // Fresh launch defaults to Simple Mode.
            val handle = SavedStateHandle()
            val vm1 = CalculatorViewModel(app, savedStateHandle = handle, converter = offlineConverter(handle))
            assertFalse(vm1.scientificExpanded)
            assertFalse(vm1.calculatorUiState.scientificExpanded)

            // Toggle to Advanced Mode and verify SavedStateHandle survival.
            vm1.setScientificExpanded(true)
            assertTrue(vm1.scientificExpanded)
            assertTrue(vm1.calculatorUiState.scientificExpanded)
            val vmRecreated = CalculatorViewModel(app, savedStateHandle = handle, converter = offlineConverter(handle))
            assertTrue(vmRecreated.scientificExpanded)

            // Wait for DataStore write to settle, then verify fresh relaunch (no SavedStateHandle) restores Advanced Mode.
            val deadline = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < deadline && !prefs.getScientificExpanded()) {
                org.robolectric.Shadows
                    .shadowOf(android.os.Looper.getMainLooper())
                    .idle()
                Thread.sleep(20)
            }
            assertTrue(prefs.getScientificExpanded())
            val vmRelaunched = CalculatorViewModel(app, savedStateHandle = null, converter = offlineConverter(null))
            assertTrue(vmRelaunched.scientificExpanded)

            // Toggle back to Simple Mode and verify relaunch restores Simple Mode.
            vmRelaunched.setScientificExpanded(false)
            val collapseDeadline = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < collapseDeadline && prefs.getScientificExpanded()) {
                org.robolectric.Shadows
                    .shadowOf(android.os.Looper.getMainLooper())
                    .idle()
                Thread.sleep(20)
            }
            assertFalse(prefs.getScientificExpanded())
            val vmRelaunchedSimple =
                CalculatorViewModel(app, savedStateHandle = null, converter = offlineConverter(null))
            assertFalse(vmRelaunchedSimple.scientificExpanded)
        } finally {
            kotlinx.coroutines.runBlocking { prefs.setScientificExpanded(false) }
        }
    }
}
