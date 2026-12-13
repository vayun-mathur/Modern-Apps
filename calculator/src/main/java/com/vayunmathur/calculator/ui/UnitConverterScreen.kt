package com.vayunmathur.calculator.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.vayunmathur.calculator.R
import com.vayunmathur.calculator.platform.UnitConverterActions
import com.vayunmathur.calculator.platform.UnitConverterUiState
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.ExpandVisibility
import com.vayunmathur.library.ui.FilledTonalIconButton
import com.vayunmathur.library.ui.IconSwapLanguages
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text

/**
 * The units tab: a plain from/to converter with no equations. The twenty-odd categories are picked
 * from a single collapsed dropdown, which keeps the converter itself the focus of the screen.
 * Stateless so it can be rendered from a `@Preview` — see `src/screenshotTest`.
 */
@Composable
fun UnitConverterScreen(
    state: UnitConverterUiState,
    actions: UnitConverterActions,
) {
    val focusManager = LocalFocusManager.current
    val swapUnitsLabel = stringResource(R.string.swap_units)
    AppScaffold(
        title = stringResource(R.string.units),
        alignment = AppBarAlignment.Center,
        isRefreshing = state.isCurrencyCategory && state.currencyLoading,
        onRefresh = if (state.isCurrencyCategory) actions::retryCurrency else null,
        refreshEnabled = state.isCurrencyCategory,
    ) { padding ->
        val category = state.categories.getOrNull(state.selectedCategoryIndex)
        val currencyEmpty = category != null && state.isCurrencyCategory && category.units.isEmpty()
        // Sibling tool, never list-detail: a single converter form, letterboxed
        // on expanded windows so it keeps a readable measure.
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Column(Modifier.fillMaxSize()) {
                CategoryDropdown(
                    categories = state.categories,
                    selectedIndex = state.selectedCategoryIndex,
                    onSelect = actions::selectCategory,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.xs),
                )
                if (currencyEmpty) {
                    if (state.currencyLoading) {
                        Box(Modifier.weight(1f).fillMaxWidth())
                    } else {
                        ErrorState(
                            title = state.currencyError ?: stringResource(R.string.currency_unavailable),
                            retryLabel = stringResource(R.string.currency_retry),
                            onRetry = actions::retryCurrency,
                            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                } else {
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        ExpandVisibility(visible = category != null) {
                            if (category != null) {
                                Column(
                                    Modifier.fillMaxWidth().padding(Spacing.lg),
                                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                                ) {
                                    OutlinedTextField(
                                        value = state.inputText,
                                        onValueChange = actions::setConverterInput,
                                        label = {
                                            Text(
                                                stringResource(R.string.converter_value),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                        singleLine = true,
                                        keyboardOptions =
                                            KeyboardOptions(
                                                keyboardType = KeyboardType.Decimal,
                                                imeAction = ImeAction.Done,
                                            ),
                                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        LabeledUnitDropdown(
                                            label = stringResource(R.string.converter_from),
                                            units = category.units,
                                            selectedToken = state.fromToken,
                                            onSelect = actions::setFrom,
                                            modifier = Modifier.weight(1f),
                                            isCurrency = state.isCurrencyCategory,
                                            updatedAtMillis = state.currencyUpdatedMillis,
                                        )
                                        FilledTonalIconButton(
                                            onClick = actions::swapUnits,
                                            modifier =
                                                Modifier
                                                    .padding(horizontal = Spacing.sm)
                                                    .clearAndSetSemantics {
                                                        role = Role.Button
                                                        contentDescription = swapUnitsLabel
                                                    },
                                        ) { IconSwapLanguages() }
                                        LabeledUnitDropdown(
                                            label = stringResource(R.string.converter_to),
                                            units = category.units,
                                            selectedToken = state.toToken,
                                            onSelect = actions::setTo,
                                            modifier = Modifier.weight(1f),
                                            isCurrency = state.isCurrencyCategory,
                                            updatedAtMillis = state.currencyUpdatedMillis,
                                        )
                                    }
                                    val toSymbol =
                                        category.units
                                            .firstOrNull { it.token == state.toToken }
                                            ?.symbol
                                            .orEmpty()
                                    Card(Modifier.fillMaxWidth()) {
                                        Column(Modifier.padding(Spacing.lg)) {
                                            Text(
                                                stringResource(R.string.converter_result),
                                                modifier = Modifier.semantics { heading() },
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 14.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            val displayOutput =
                                                if (state.outputText.isEmpty()) "—" else "${state.outputText} $toSymbol"
                                            Text(
                                                displayOutput,
                                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                                fontSize = 28.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
