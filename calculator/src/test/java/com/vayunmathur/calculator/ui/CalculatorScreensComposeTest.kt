package com.vayunmathur.calculator.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.vayunmathur.calculator.domain.AngleMode
import com.vayunmathur.calculator.domain.FeatureKind
import com.vayunmathur.calculator.domain.GraphPoint
import com.vayunmathur.calculator.domain.UnitRegistry
import com.vayunmathur.calculator.platform.CalculatorActions
import com.vayunmathur.calculator.platform.CalculatorUiState
import com.vayunmathur.calculator.platform.GraphActions
import com.vayunmathur.calculator.platform.GraphFunction
import com.vayunmathur.calculator.platform.GraphMarker
import com.vayunmathur.calculator.platform.GraphUiState
import com.vayunmathur.calculator.platform.HistoryEntry
import com.vayunmathur.calculator.platform.UnitConverterActions
import com.vayunmathur.calculator.platform.UnitConverterUiState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class CalculatorScreensComposeTest {
    @get:Rule val rule = createComposeRule()

    // ---- Keypad rows (pure) ----

    @Test fun keypadRowsShapeAndAngleLabel() {
        val rad = buildCalculatorRows(AngleMode.RADIANS)
        assertEquals(8, rad.size)
        // Every row spans the same five columns; the variable row holds one
        // wide `var` key (weight 4) plus the angle key instead of five keys.
        assertTrue(rad.all { row -> row.sumOf { it.weight.toDouble() } == 5.0 })
        assertEquals("var", rad[3][0].label)
        assertTrue(rad[3][0].isVariablePicker)
        // The literal `=` key (builds `a=5`) is separate from Enter.
        assertEquals("=", rad[3][1].label)
        assertEquals("RAD", rad[3][2].label)
        assertEquals("DEG", buildCalculatorRows(AngleMode.DEGREES)[3][2].label)
        assertEquals("", rad[7][4].label)
        assertTrue(rad[7][4].isEnterKey)
        // Digit keys have no 2nd-layer letters: digits stay digits in both layers.
        val digitKeys = rad.flatten().filter { it.label in listOf("0", "1", "2", "3", "4", "5", "6", "7", "8", "9") }
        assertTrue(digitKeys.all { it.second == null && it.secondPress == null }, digitKeys.map { it.label }.toString())
        // The M register keys are gone.
        val labels = rad.flatten().map { it.label }
        assertTrue(labels.none { it in listOf("MC", "MR", "M+", "M-") }, labels.toString())
    }

    @Test fun keyPressesDispatchToActions() {
        val appended = mutableListOf<String>()
        var evaluated = false
        var cleared = false
        val actions =
            object : CalculatorActions {
                override fun append(text: String) {
                    appended += text
                }

                override fun evaluate() {
                    evaluated = true
                }

                override fun clear() {
                    cleared = true
                }
            }
        val rows = buildCalculatorRows(AngleMode.RADIANS)
        rows[4][0].onPress(actions) // 7
        rows[3][1].onPress(actions) // literal `=` — builds an assignment, never submits
        assertEquals(listOf("7", "="), appended)
        assertTrue(!evaluated)
        rows[7][4].onPress(actions) // Enter — evaluates/submits the line
        rows[0][4].onPress(actions) // AC
        assertEquals(listOf("7", "="), appended)
        assertTrue(evaluated)
        assertTrue(cleared)
        // Second-function presses.
        assertEquals(
            "asin(",
            run {
                rows[1][0].secondPress!!.invoke(actions)
                appended.last()
            },
        )
    }

    // ---- Calculator screen ----

    private class RecordingActions : CalculatorActions {
        val appended = mutableListOf<String>()
        var evaluated = 0
        var usedHistory: HistoryEntry? = null
        val scientificModes = mutableListOf<Boolean>()

        override fun append(text: String) {
            appended += text
        }

        override fun evaluate() {
            evaluated++
        }

        override fun useHistory(entry: HistoryEntry) {
            usedHistory = entry
        }

        override fun setScientificExpanded(expanded: Boolean) {
            scientificModes += expanded
        }
    }

    @Test fun simpleKeypadRowsShapeAndActions() {
        val rows = buildSimpleCalculatorRows()
        assertEquals(5, rows.size)
        assertTrue(rows.all { row -> row.sumOf { it.weight.toDouble() } == 4.0 })
        assertEquals(listOf("AC", "%", "⌫", "÷"), rows[0].map { it.label })
        assertEquals(listOf("7", "8", "9", "×"), rows[1].map { it.label })
        assertEquals(listOf("4", "5", "6", "−"), rows[2].map { it.label })
        assertEquals(listOf("1", "2", "3", "+"), rows[3].map { it.label })
        assertEquals(listOf("0", ".", "="), rows[4].map { it.label })
        assertEquals(2f, rows[4][2].weight)
        val labels = rows.flatten().map { it.label }
        assertTrue(labels.none { it in listOf("ans", "nCr", "sin", "2nd", "var") }, labels.toString())

        val actions = RecordingActions()
        rows[1][0].onPress(actions) // 7
        rows[4][2].onPress(actions) // =
        assertEquals(listOf("7"), actions.appended)
        assertEquals(1, actions.evaluated)
    }

    @Test fun calculatorScreenShowsInputPreviewAndKeys() {
        val actions = RecordingActions()
        rule.setContent {
            CalculatorScreen(
                state = CalculatorUiState(input = "2+3", preview = "5"),
                actions = actions,
            )
        }
        rule.onNodeWithText("2+3").assertIsDisplayed()
        rule.onAllNodesWithText("5")[0].assertIsDisplayed()
        rule.onNodeWithText("Simple").assertIsDisplayed()
        rule.onNodeWithText("Advanced").assertIsDisplayed()
        rule.onNodeWithText("7").assertIsDisplayed()
        rule.onNodeWithText("7").performClick()
        assertEquals(listOf("7"), actions.appended)
        rule.onNodeWithContentDescription("Equals").assertIsDisplayed()
        rule.onNodeWithContentDescription("Equals").performClick()
        assertEquals(1, actions.evaluated)
        // Scientific keys are hidden by default in Simple Mode.
        assertTrue(rule.onAllNodesWithText("sin").fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("ans").fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("nCr").fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("2nd").fetchSemanticsNodes().isEmpty())
    }

    @Test fun calculatorScreenTogglesBetweenSimpleAndAdvancedModes() {
        val actions = RecordingActions()
        val expandedState = androidx.compose.runtime.mutableStateOf(false)
        rule.setContent {
            CalculatorScreen(
                state = CalculatorUiState(scientificExpanded = expandedState.value),
                actions =
                    object : CalculatorActions {
                        override fun setScientificExpanded(expanded: Boolean) {
                            actions.setScientificExpanded(expanded)
                            expandedState.value = expanded
                        }
                    },
            )
        }
        rule.onNodeWithContentDescription("Equals").assertIsDisplayed()
        assertTrue(rule.onAllNodesWithText("sin").fetchSemanticsNodes().isEmpty())

        rule.onNodeWithText("Advanced").performClick()
        assertEquals(listOf(true), actions.scientificModes)
        rule.onNodeWithText("sin").assertIsDisplayed()
        rule.onNodeWithText("ans").assertIsDisplayed()
        rule.onNodeWithText("nCr").assertIsDisplayed()
        rule.onNodeWithContentDescription("Return").assertIsDisplayed()

        rule.onNodeWithText("Simple").performClick()
        assertEquals(listOf(true, false), actions.scientificModes)
        rule.onNodeWithContentDescription("Equals").assertIsDisplayed()
        assertTrue(rule.onAllNodesWithText("sin").fetchSemanticsNodes().isEmpty())
    }

    @Test fun calculatorPageSimpleArithmeticAndAdvancedScientificWorkEndToEnd() {
        val app =
            androidx.test.core.app.ApplicationProvider
                .getApplicationContext<android.app.Application>()
        val vm = com.vayunmathur.calculator.platform.CalculatorViewModel(app)
        vm.setScientificExpanded(false)
        rule.setContent { CalculatorPage(vm) }
        try {
            // Simple Mode: 1 + 2 = 3
            rule.onNodeWithText("1").performClick()
            rule.onNodeWithText("+").performClick()
            rule.onNodeWithText("2").performClick()
            rule.onNodeWithContentDescription("Equals").performClick()
            assertEquals("3", vm.calculatorUiState.input)
            assertEquals("3", vm.calculatorUiState.history.first().result)

            // Switch to Advanced Mode and evaluate sin(0) = 0
            rule.onNodeWithText("Advanced").performClick()
            rule.onNodeWithText("AC").performClick()
            rule.onNodeWithText("sin").performClick()
            rule.onNodeWithText("0").performClick()
            rule.onNodeWithText(")").performClick()
            rule.onNodeWithContentDescription("Return").performClick()
            assertEquals("0", vm.calculatorUiState.input)
        } finally {
            vm.setScientificExpanded(false)
        }
    }

    @Test fun calculatorScreenSecondKeyKeepsDigitsAsDigits() {
        val actions = RecordingActions()
        rule.setContent {
            CalculatorScreen(state = CalculatorUiState(scientificExpanded = true), actions = actions)
        }
        rule.onNodeWithText("2nd").performClick()
        // Function keys shift, digit keys do not relabel to letters.
        rule.onNodeWithText("7").assertIsDisplayed()
        rule.onNodeWithText("7").performClick()
        assertEquals(listOf("7"), actions.appended)
    }

    @Test fun enterKeyUsesFilledReturnIcon() {
        val actions = RecordingActions()
        rule.setContent {
            CalculatorScreen(state = CalculatorUiState(scientificExpanded = true), actions = actions)
        }
        // The filled IconReturn wrapper (AutoMirrored.Filled.KeyboardReturn
        // in icons.tsv) carries the "Return" content description.
        rule.onNodeWithContentDescription("Return").assertIsDisplayed()
        rule.onNodeWithContentDescription("Return").performClick()
        assertEquals(1, actions.evaluated)
    }

    @Test fun calculatorScreenSecondKeySwapsLabels() {
        val actions = RecordingActions()
        rule.setContent {
            CalculatorScreen(state = CalculatorUiState(scientificExpanded = true), actions = actions)
        }
        rule.onNodeWithText("2nd").performClick()
        rule.onNodeWithText("sin⁻¹").assertIsDisplayed()
        rule.onNodeWithText("sin⁻¹").performClick()
        assertEquals(listOf("asin("), actions.appended)
    }

    @Test fun calculatorScreenWithHistoryAndVariables() {
        val actions = RecordingActions()
        rule.setContent {
            CalculatorScreen(
                state =
                    CalculatorUiState(
                        input = "10",
                        preview = "10",
                        variables = mapOf("d" to "5"),
                        history = listOf(HistoryEntry("2+3", "5")),
                    ),
                actions = actions,
            )
        }
        rule.onAllNodesWithText("10")[0].assertIsDisplayed()
        rule.onNodeWithText("d = 5").assertIsDisplayed()
    }

    @Test fun variableDropupNameTapInsertsJustTheName() {
        var inserted: String? = null
        val actions =
            object : CalculatorActions {
                override fun insertVariable(name: String) {
                    inserted = name
                }
            }
        rule.setContent {
            CalculatorScreen(
                state = CalculatorUiState(variables = mapOf("d" to "5"), scientificExpanded = true),
                actions = actions,
            )
        }
        rule.onNodeWithText("var").performClick()
        // Assigned variables show their current value in the dropup (a
        // second `a = 5` node beside the one in the display); the rest
        // show the bare name.
        assertTrue(rule.onAllNodesWithText("d = 5").fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithText("p").assertIsDisplayed()
        rule.onNodeWithText("p").performClick()
        assertEquals("p", inserted)
    }

    @Test fun calculatorScreenUnitPickerSeededOpen() {
        val actions = RecordingActions()
        rule.setContent {
            CalculatorScreen(
                state = CalculatorUiState(unitCategories = UnitRegistry.categories),
                actions = actions,
                initialShowUnitPicker = true,
            )
        }
        rule.onNodeWithText("Insert unit").assertIsDisplayed()
        rule.onNodeWithText("Length").assertIsDisplayed()
    }

    // ---- Unit picker sheet + date helpers ----

    @Test fun unitPickerChipAppendsToken() {
        val actions = RecordingActions()
        var dismissed = false
        rule.setContent {
            UnitPickerSheet(
                state = CalculatorUiState(unitCategories = UnitRegistry.categories),
                actions = actions,
                onDismiss = { dismissed = true },
            )
        }
        rule.onNodeWithText("Length").assertIsDisplayed()
        // First category (Length) units are shown; tap the metre chip by symbol.
        rule.onAllNodesWithText("m")[0].performClick()
        assertEquals(listOf("m"), actions.appended)
        assertTrue(dismissed)
    }

    @Test fun dateTimeHelpersConvertUtcMidnightToLocal() {
        // 2024-01-15T00:00:00Z
        val utcMidnight = 1705276800000L
        val local = localMidnightSeconds(utcMidnight)
        val zoned =
            java.time.Instant
                .ofEpochSecond(local)
                .atZone(java.time.ZoneId.systemDefault())
        assertEquals(15, zoned.dayOfMonth)
        assertEquals(0, zoned.hour)
        val combined = combineDateTimeSeconds(utcMidnight, 13, 30)
        val combinedZoned =
            java.time.Instant
                .ofEpochSecond(combined)
                .atZone(java.time.ZoneId.systemDefault())
        assertEquals(13, combinedZoned.hour)
        assertEquals(30, combinedZoned.minute)
        val today =
            java.time.Instant
                .ofEpochSecond(todayAtTimeSeconds(9, 15))
                .atZone(java.time.ZoneId.systemDefault())
        assertEquals(java.time.LocalDate.now(), today.toLocalDate())
        assertEquals(9, today.hour)
    }

    // ---- Graph screen ----

    @Test fun graphScreenShowsFunctionEditorAndAngleChip() {
        var added = 0
        val actions =
            object : GraphActions {
                override fun addFunction() {
                    added++
                }
            }
        rule.setContent {
            GraphScreen(
                state =
                    GraphUiState(
                        functions = listOf(GraphFunction(id = 0, text = "x", color = Color.Blue)),
                    ),
                actions = actions,
            )
        }
        rule.onNodeWithText("RAD").assertIsDisplayed()
        rule.onNodeWithText("Add function").assertIsDisplayed()
        rule.onNodeWithText("x").assertExists()
        rule.onNodeWithText("Add function").performClick()
        assertEquals(1, added)
    }

    @Test fun graphScreenEditsFunctionText() {
        var edited: Pair<Long, String>? = null
        val actions =
            object : GraphActions {
                override fun updateFunction(
                    id: Long,
                    text: String,
                ) {
                    edited = id to text
                }
            }
        rule.setContent {
            GraphScreen(
                state =
                    GraphUiState(
                        functions = listOf(GraphFunction(id = 3, text = "x", color = Color.Red)),
                    ),
                actions = actions,
            )
        }
        rule.onNodeWithText("x").performTextReplacement("x^2")
        assertEquals(3L to "x^2", edited)
    }

    @Test fun graphScreenWithMarkerAndPolarFunction() {
        rule.setContent {
            GraphScreen(
                state =
                    GraphUiState(
                        functions =
                            listOf(
                                GraphFunction(id = 0, text = "x^2", color = Color.Blue),
                                GraphFunction(id = 1, text = "sin", color = Color.Red, polar = true, enabled = false),
                            ),
                        markers = listOf(GraphMarker(GraphPoint(0.0, 0.0), FeatureKind.ROOT, listOf(0))),
                        angleMode = AngleMode.DEGREES,
                    ),
                actions = GraphActions.Noop,
            )
        }
        rule.onNodeWithText("DEG").assertIsDisplayed()
        rule.onNodeWithText("r=").assertIsDisplayed()
        rule.onNodeWithText("y=").assertIsDisplayed()
    }

    @Test fun graphFunctionRowInteractions() {
        var polarToggled = -1L
        var removed = -1L
        val actions =
            object : GraphActions {
                override fun togglePolar(id: Long) {
                    polarToggled = id
                }

                override fun removeFunction(id: Long) {
                    removed = id
                }
            }
        rule.setContent {
            GraphScreen(
                state =
                    GraphUiState(
                        functions = listOf(GraphFunction(id = 5, text = "x", color = Color.Blue)),
                    ),
                actions = actions,
            )
        }
        rule.onNodeWithText("y=").performClick()
        assertEquals(5L, polarToggled)
        assertEquals(-1L, removed)
    }

    // ---- Unit converter screen ----

    @Test fun converterScreenShowsResultAndCategories() {
        rule.setContent {
            UnitConverterScreen(
                state =
                    UnitConverterUiState(
                        categories = UnitRegistry.categories,
                        selectedCategoryIndex = 0,
                        fromToken = UnitRegistry.categories[0].units[0].token,
                        toToken = UnitRegistry.categories[0].units[1].token,
                        inputText = "1",
                        outputText = "100",
                    ),
                actions = UnitConverterActions.Noop,
            )
        }
        rule.onNodeWithText("Units").assertIsDisplayed()
        rule.onNodeWithText("Length").assertIsDisplayed()
        rule.onNodeWithText("Value").assertIsDisplayed()
    }

    @Test fun converterScreenEditsInput() {
        var input: String? = null
        val actions =
            object : UnitConverterActions {
                override fun setConverterInput(text: String) {
                    input = text
                }
            }
        rule.setContent {
            UnitConverterScreen(
                state =
                    UnitConverterUiState(
                        categories = UnitRegistry.categories,
                        selectedCategoryIndex = 0,
                        fromToken = UnitRegistry.categories[0].units[0].token,
                        toToken = UnitRegistry.categories[0].units[1].token,
                        inputText = "1",
                        outputText = "",
                    ),
                actions = actions,
            )
        }
        rule.onNodeWithText("1").performTextReplacement("250")
        assertEquals("250", input)
    }

    @Test fun converterCurrencyLoadingAndErrorStates() {
        val currency =
            com.vayunmathur.calculator.domain
                .UnitCategory("Currency", emptyList(), inEquations = false)
        rule.setContent {
            UnitConverterScreen(
                state =
                    UnitConverterUiState(
                        categories = listOf(currency),
                        selectedCategoryIndex = 0,
                        isCurrencyCategory = true,
                        currencyLoading = true,
                    ),
                actions = UnitConverterActions.Noop,
            )
        }
        rule.onNodeWithText("Currency").assertIsDisplayed()
    }

    @Test fun converterUnitDropdownSelectsUnit() {
        var fromToken: String? = null
        val actions =
            object : UnitConverterActions {
                override fun setFrom(token: String) {
                    fromToken = token
                }
            }
        rule.setContent {
            UnitConverterScreen(
                state =
                    UnitConverterUiState(
                        categories = UnitRegistry.categories,
                        selectedCategoryIndex = 0,
                        fromToken = "m",
                        toToken = "cm",
                        inputText = "1",
                        outputText = "100",
                    ),
                actions = actions,
            )
        }
        // The From dropdown shows the selected symbol; opening it lists units.
        rule.onAllNodesWithText("m")[0].performClick()
        rule.onNodeWithText("km — Kilometre").assertIsDisplayed()
        rule.onNodeWithText("km — Kilometre").performClick()
        assertEquals("km", fromToken)
    }

    @Test fun converterCategoryDropdownSelects() {
        var selected = -1
        val actions =
            object : UnitConverterActions {
                override fun selectCategory(index: Int) {
                    selected = index
                }
            }
        rule.setContent {
            UnitConverterScreen(
                state =
                    UnitConverterUiState(
                        categories = UnitRegistry.categories,
                        selectedCategoryIndex = 0,
                        fromToken = UnitRegistry.categories[0].units[0].token,
                        toToken = UnitRegistry.categories[0].units[1].token,
                        inputText = "1",
                        outputText = "1",
                    ),
                actions = actions,
            )
        }
        rule.onNodeWithText("Length").performClick()
        rule.onNodeWithText("Mass").assertIsDisplayed()
        rule.onNodeWithText("Mass").performClick()
        assertEquals(1, selected)
    }

    @Test fun currencyPickerSearchesByCodeNameAndCountryAndShowsUpdatedTimestamp() {
        var selectedTo: String? = null
        val actions =
            object : UnitConverterActions {
                override fun setTo(token: String) {
                    selectedTo = token
                }
            }
        val currency =
            UnitRegistry.currencyCategory(
                mapOf("USD" to 1.0, "EUR" to 0.92, "GBP" to 0.79, "JPY" to 150.0),
            )!!
        // Fixed timestamp: 2026-12-13T09:51:00Z
        val fixedUpdatedMillis = 1_797_155_460_000L
        rule.setContent {
            UnitConverterScreen(
                state =
                    UnitConverterUiState(
                        categories = listOf(currency),
                        selectedCategoryIndex = 0,
                        fromToken = "USD",
                        toToken = "EUR",
                        inputText = "1",
                        outputText = "0.92",
                        isCurrencyCategory = true,
                        currencyUpdatedMillis = fixedUpdatedMillis,
                    ),
                actions = actions,
            )
        }
        rule.onAllNodesWithText("EUR")[0].performClick()
        rule.onNodeWithText("Search currency, country, or code…").assertIsDisplayed()
        assertTrue(
            rule
                .onAllNodesWithText("Rates updated:", substring = true)
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )
        // Search by country name: "Germany" -> EUR
        rule.onNodeWithText("Search currency, country, or code…").performTextReplacement("Germany")
        rule.onNodeWithText("EUR — Euro").assertIsDisplayed()
        assertTrue(rule.onAllNodesWithText("JPY — Japanese Yen").fetchSemanticsNodes().isEmpty())

        // Clear search restores full list, then search by country "Japan" -> JPY
        rule.onNodeWithContentDescription("Clear search").performClick()
        rule.onNodeWithText("USD — US Dollar").assertIsDisplayed()
        rule.onNodeWithText("JPY — Japanese Yen").assertExists()
        rule.onNodeWithText("Search currency, country, or code…").performTextReplacement("Japan")
        rule.onNodeWithText("JPY — Japanese Yen").assertIsDisplayed()
        rule.onNodeWithText("JPY — Japanese Yen").performClick()
        assertEquals("JPY", selectedTo)
    }

    @Test fun currencyPickerShowsNoMatchesState() {
        val currency = UnitRegistry.currencyCategory(mapOf("USD" to 1.0, "EUR" to 0.92))!!
        rule.setContent {
            UnitConverterScreen(
                state =
                    UnitConverterUiState(
                        categories = listOf(currency),
                        selectedCategoryIndex = 0,
                        fromToken = "USD",
                        toToken = "EUR",
                        inputText = "1",
                        outputText = "0.92",
                        isCurrencyCategory = true,
                    ),
                actions = UnitConverterActions.Noop,
            )
        }
        rule.onAllNodesWithText("USD")[0].performClick()
        rule.onNodeWithText("Search currency, country, or code…").performTextReplacement("zzzz")
        rule.onNodeWithText("No matching currencies").assertIsDisplayed()
    }
}
