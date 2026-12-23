package com.vayunmathur.calculator.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.calculator.domain.AngleMode
import com.vayunmathur.calculator.domain.FeatureKind
import com.vayunmathur.calculator.domain.GraphPoint
import com.vayunmathur.calculator.domain.UnitCategory
import com.vayunmathur.calculator.domain.UnitRegistry
import com.vayunmathur.calculator.platform.CalculatorActions
import com.vayunmathur.calculator.platform.CalculatorUiState
import com.vayunmathur.calculator.platform.GraphActions
import com.vayunmathur.calculator.platform.GraphFunction
import com.vayunmathur.calculator.platform.GraphMarker
import com.vayunmathur.calculator.platform.GraphTabColors
import com.vayunmathur.calculator.platform.GraphUiState
import com.vayunmathur.calculator.platform.GraphViewport
import com.vayunmathur.calculator.platform.UnitConverterActions
import com.vayunmathur.calculator.platform.UnitConverterUiState
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Spacing

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Fixed deterministic instants for currency-picker rate timestamps (2026-12-15 UTC). */
private const val FIXED_NOW_MILLIS = 1797355800000L
private const val FIXED_TODAY_MILLIS = 1797352200000L
private const val FIXED_YESTERDAY_MILLIS = 1797269400000L

private val SampleCurrencyCategory: UnitCategory =
    requireNotNull(
        UnitRegistry.currencyCategory(
            mapOf(
                "USD" to 1.0,
                "EUR" to 0.92,
                "GBP" to 0.79,
                "JPY" to 153.2,
                "CAD" to 1.38,
                "INR" to 84.5,
            ),
        ),
    )

/**
 * Non-store-listing screenshot previews (`group = "translate"`) covering every
 * UI string in `:calculator` with exact red-box captures in `strings.json`.
 */
class TranslatePreviews {
    @PreviewTest
    @Preview(name = "90-second-layer-units", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90SecondLayerAndUnitOptions() {
        val lengthUnits = UnitRegistry.categories[0].units
        DynamicTheme(darkTheme = true) {
            CalculatorScreen(
                state =
                    CalculatorUiState(
                        input = "5 km",
                        preview = "5 km",
                        angleMode = AngleMode.DEGREES,
                        unitOptions = lengthUnits.take(5),
                        selectedUnit = lengthUnits[2],
                        scientificExpanded = true,
                    ),
                actions = CalculatorActions.Noop,
                initialSecond = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-unit-picker-time", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91UnitPickerAbsoluteTime() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                CalculatorScreen(
                    state =
                        CalculatorUiState(
                            input = "12 + 34",
                            preview = "46",
                            unitCategories = UnitRegistry.categories,
                        ),
                    actions = CalculatorActions.Noop,
                )
                UnitPickerSheet(
                    state = CalculatorUiState(unitCategories = UnitRegistry.categories),
                    actions = CalculatorActions.Noop,
                    onDismiss = {},
                    initialCategoryIndex = 3,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-time-picker", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92TimePickerDialog() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                CalculatorScreen(
                    state = CalculatorUiState(input = "0", preview = "0"),
                    actions = CalculatorActions.Noop,
                )
                TimePickerModal(
                    onDismiss = {},
                    onConfirm = { _, _ -> },
                    initialHour = 9,
                    initialMinute = 30,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-graph-features-polar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93GraphFeaturesPolar() {
        val colors = GraphTabColors
        DynamicTheme(darkTheme = true) {
            GraphScreen(
                state =
                    GraphUiState(
                        functions =
                            listOf(
                                GraphFunction(id = 0, text = "x^2/4 - 3", color = colors[0]),
                                GraphFunction(id = 1, text = "3*cos(2*x)", color = colors[1], polar = true),
                            ),
                        markers =
                            listOf(
                                GraphMarker(GraphPoint(-3.464, 0.0), FeatureKind.ROOT, listOf(0L)),
                                GraphMarker(GraphPoint(0.0, -3.0), FeatureKind.Y_INTERCEPT, listOf(0L)),
                                GraphMarker(GraphPoint(-2.5, -5.0), FeatureKind.MINIMUM, listOf(0L)),
                                GraphMarker(GraphPoint(0.0, 3.0), FeatureKind.MAXIMUM, listOf(1L)),
                                GraphMarker(GraphPoint(2.2, 1.5), FeatureKind.INTERSECTION, listOf(0L, 1L)),
                            ),
                        angleMode = AngleMode.RADIANS,
                        viewport = GraphViewport(centerX = 0.0, centerY = 0.0, scale = 42.0),
                    ),
                actions = GraphActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-graph-collapsed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94GraphCollapsed() {
        val colors = GraphTabColors
        DynamicTheme(darkTheme = true) {
            GraphScreen(
                state =
                    GraphUiState(
                        functions = listOf(GraphFunction(id = 0, text = "sin(x)", color = colors[0])),
                        angleMode = AngleMode.DEGREES,
                        viewport = GraphViewport(centerX = 0.0, centerY = 0.0, scale = 42.0),
                    ),
                actions = GraphActions.Noop,
                initialExpanded = false,
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-currency-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95CurrencyUnavailable() {
        val categories = UnitRegistry.categories + UnitCategory("Currency", emptyList(), inEquations = false)
        DynamicTheme(darkTheme = true) {
            UnitConverterScreen(
                state =
                    UnitConverterUiState(
                        categories = categories,
                        selectedCategoryIndex = categories.lastIndex,
                        isCurrencyCategory = true,
                        currencyLoading = false,
                        currencyError = null,
                    ),
                actions = UnitConverterActions.Noop,
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-currency-picker", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96CurrencyPicker() {
        CurrencyPickerPreviewHost(query = "", updatedAtMillis = FIXED_TODAY_MILLIS)
    }

    @PreviewTest
    @Preview(name = "97-currency-no-matches", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97CurrencyPickerNoMatches() {
        CurrencyPickerPreviewHost(query = "ZZZ", updatedAtMillis = FIXED_YESTERDAY_MILLIS)
    }

    @PreviewTest
    @Preview(name = "98-widget-settings", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98WidgetSettings() {
        DynamicTheme(darkTheme = true) {
            CalculatorWidgetSettingsContent(
                transparent = true,
                enabled = true,
                onCheckedChange = {},
                onNavigateBack = {},
            )
        }
    }
}

@Composable
private fun CurrencyPickerPreviewHost(
    query: String,
    updatedAtMillis: Long,
) {
    val categories = UnitRegistry.categories + SampleCurrencyCategory
    DynamicTheme(darkTheme = true) {
        Box(Modifier.fillMaxSize()) {
            UnitConverterScreen(
                state =
                    UnitConverterUiState(
                        categories = categories,
                        selectedCategoryIndex = categories.lastIndex,
                        fromToken = "USD",
                        toToken = "EUR",
                        inputText = "100",
                        outputText = "92",
                        isCurrencyCategory = true,
                        currencyUpdatedMillis = updatedAtMillis,
                    ),
                actions = UnitConverterActions.Noop,
            )
            Card(
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.lg)
                        .padding(top = 240.dp),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    CurrencyPickerMenuContent(
                        units = SampleCurrencyCategory.units,
                        selectedToken = "USD",
                        query = query,
                        onQueryChange = {},
                        updatedAtMillis = updatedAtMillis,
                        listMaxHeight = 360.dp,
                        onSelect = {},
                        onDismiss = {},
                        nowMillis = FIXED_NOW_MILLIS,
                    )
                }
            }
        }
    }
}
