package com.vayunmathur.calculator.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.calculator.platform.CalculatorViewModel

/** Binds [CalculatorViewModel] to the stateless [CalculatorScreen]. */
@Composable
fun CalculatorPage(viewModel: CalculatorViewModel) {
    CalculatorScreen(state = viewModel.calculatorUiState, actions = viewModel)
}
