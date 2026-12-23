package com.vayunmathur.calculator.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vayunmathur.calculator.domain.AngleMode
import com.vayunmathur.calculator.domain.UnitRegistry
import com.vayunmathur.calculator.platform.CalculatorActions
import com.vayunmathur.calculator.platform.CalculatorUiState
import com.vayunmathur.calculator.platform.GraphActions
import com.vayunmathur.calculator.platform.GraphFunction
import com.vayunmathur.calculator.platform.GraphUiState
import com.vayunmathur.calculator.platform.HistoryEntry
import com.vayunmathur.calculator.platform.UnitConverterActions
import com.vayunmathur.calculator.platform.UnitConverterUiState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class DeepAuditAccessibilityAndTabletTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun calculatorKeypadAndDisplayExposeTalkBackSemanticsAndLiveRegion() {
        rule.setContent {
            CalculatorScreen(
                state = CalculatorUiState(input = "6*7", preview = "42", scientificExpanded = true),
                actions = CalculatorActions.Noop,
            )
        }
        rule.onNodeWithContentDescription("Insert unit").assertIsDisplayed()
        rule.onNodeWithContentDescription("Multiply").assertIsDisplayed()
        rule.onNodeWithContentDescription("Divide").assertIsDisplayed()
        rule.onNodeWithContentDescription("Square root").assertIsDisplayed()
        rule.onNodeWithContentDescription("Pi").assertIsDisplayed()
        rule.onNodeWithContentDescription("Power").assertIsDisplayed()
        rule.onNodeWithContentDescription("Backspace").assertIsDisplayed()
        rule.onNodeWithContentDescription("All clear").assertIsDisplayed()
        rule.onNodeWithContentDescription("Equals, assign variable").assertIsDisplayed()
        rule.onNodeWithContentDescription("Sine").assertIsDisplayed()
        rule.onNodeWithContentDescription("Logarithm base 10").assertIsDisplayed()
        rule.onNodeWithContentDescription("Variables").assertIsDisplayed()
        rule.onNodeWithContentDescription("Return").assertIsDisplayed()

        // Preview announces updates politely to TalkBack.
        rule
            .onNodeWithText("42")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        // Toggling 2nd updates shifted key descriptions.
        rule.onNodeWithContentDescription("Second functions").performClick()
        rule.onNodeWithContentDescription("Inverse sine").assertIsDisplayed()
        rule.onNodeWithContentDescription("Cube root").assertIsDisplayed()
        rule.onNodeWithContentDescription("Square").assertIsDisplayed()
    }

    @Test
    fun simpleModeKeypadExposesAccessibleModeToggleAndEqualsLabel() {
        rule.setContent {
            CalculatorScreen(
                state = CalculatorUiState(input = "6*7", preview = "42"),
                actions = CalculatorActions.Noop,
            )
        }
        rule.onNodeWithText("Simple").assertIsDisplayed()
        rule.onNodeWithText("Advanced").assertIsDisplayed()
        rule.onNodeWithContentDescription("All clear").assertIsDisplayed()
        rule.onNodeWithContentDescription("Modulo").assertIsDisplayed()
        rule.onNodeWithContentDescription("Backspace").assertIsDisplayed()
        rule.onNodeWithContentDescription("Divide").assertIsDisplayed()
        rule.onNodeWithContentDescription("Multiply").assertIsDisplayed()
        rule.onNodeWithContentDescription("Minus").assertIsDisplayed()
        rule.onNodeWithContentDescription("Plus").assertIsDisplayed()
        rule.onNodeWithContentDescription("Decimal point").assertIsDisplayed()
        rule.onNodeWithContentDescription("Equals").assertIsDisplayed()
    }

    @Test
    fun unitConverterExposesSwapUnitsLabelAndResultLiveRegion() {
        var swapped = 0
        val actions =
            object : UnitConverterActions {
                override fun swapUnits() {
                    swapped++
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
        rule.onNodeWithContentDescription("Swap units").assertIsDisplayed()
        rule.onNodeWithContentDescription("Swap units").performClick()
        assertEquals(1, swapped)
        rule
            .onNodeWithText("100 cm")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun graphScreenExposesAccessibleControls() {
        rule.setContent {
            GraphScreen(
                state =
                    GraphUiState(
                        functions = listOf(GraphFunction(id = 0, text = "x^2", color = Color.Blue)),
                        angleMode = AngleMode.RADIANS,
                    ),
                actions = GraphActions.Noop,
            )
        }
        rule.onNodeWithContentDescription("Function graph").assertIsDisplayed()
        rule.onNodeWithContentDescription("Angle mode: radians").assertIsDisplayed()
        rule.onNodeWithContentDescription("Collapse function list").assertIsDisplayed()
        rule.onNodeWithContentDescription("Cartesian coordinates, y equals").assertIsDisplayed()
        rule.onNodeWithContentDescription("Remove function").assertIsDisplayed()
        rule.onNodeWithContentDescription("Show or hide this curve").assertIsDisplayed()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-land")
class ExpandedTabletLayoutTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun calculatorScreenRendersSideBySideOnExpandedTablet() {
        rule.setContent {
            CalculatorScreen(
                state =
                    CalculatorUiState(
                        input = "12*8",
                        preview = "96",
                        history = listOf(HistoryEntry("2+2", "4")),
                    ),
                actions = CalculatorActions.Noop,
            )
        }
        rule.onNodeWithText("12×8").assertIsDisplayed()
        rule.onNodeWithText("96").assertIsDisplayed()
        rule.onNodeWithText("Simple").assertIsDisplayed()
        rule.onNodeWithText("Advanced").assertIsDisplayed()
        rule.onNodeWithText("7").assertIsDisplayed()
        rule.onNodeWithContentDescription("Equals").assertIsDisplayed()
    }

    @Test
    fun calculatorScreenRendersAdvancedSideBySideOnExpandedTablet() {
        rule.setContent {
            CalculatorScreen(
                state =
                    CalculatorUiState(
                        input = "12*8",
                        preview = "96",
                        history = listOf(HistoryEntry("2+2", "4")),
                        scientificExpanded = true,
                    ),
                actions = CalculatorActions.Noop,
            )
        }
        rule.onNodeWithText("sin").assertIsDisplayed()
        rule.onNodeWithContentDescription("Return").assertIsDisplayed()
    }

    @Test
    fun graphScreenRendersSideBySideOnExpandedTablet() {
        rule.setContent {
            GraphScreen(
                state =
                    GraphUiState(
                        functions = listOf(GraphFunction(id = 0, text = "sin(x)", color = Color.Blue)),
                    ),
                actions = GraphActions.Noop,
            )
        }
        rule.onNodeWithContentDescription("Function graph").assertIsDisplayed()
        rule.onNodeWithText("Add function").assertIsDisplayed()
        rule.onNodeWithText("sin(x)").assertIsDisplayed()
    }
}
