package com.vayunmathur.astronomy.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.astronomy.Route
import com.vayunmathur.astronomy.platform.AstronomyViewModel
import com.vayunmathur.library.util.NavBackStack

/** Binds [AstronomyViewModel] to the stateless [SearchScreen]. */
@Composable
fun SearchPage(
    backStack: NavBackStack<Route>,
    viewModel: AstronomyViewModel,
) {
    val catalogReady by viewModel.catalogReady.collectAsState()
    SearchScreen(backStack = backStack, actions = viewModel, catalogReady = catalogReady)
}
