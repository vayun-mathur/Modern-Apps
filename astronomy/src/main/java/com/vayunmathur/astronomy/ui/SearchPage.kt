package com.vayunmathur.astronomy.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.vayunmathur.astronomy.Route
import com.vayunmathur.astronomy.platform.AstronomyViewModel
import com.vayunmathur.library.util.NavBackStack

/** Binds [AstronomyViewModel] to the stateless [SearchScreen]. */
@Composable
fun SearchPage(
    backStack: NavBackStack<Route>,
    viewModel: AstronomyViewModel,
) {
    SearchScreen(backStack = backStack, actions = viewModel)
}
