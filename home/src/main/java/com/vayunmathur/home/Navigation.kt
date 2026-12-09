package com.vayunmathur.home

import androidx.compose.runtime.Composable
import com.vayunmathur.home.platform.HomeViewModel
import com.vayunmathur.home.ui.PhoneNavigation
import com.vayunmathur.home.ui.TvNavigation

/**
 * Navigation host for phone and TV client layouts.
 *
 * Both form factors consume the same [HomeViewModel] against the dedicated
 * hardware Matter hub; [isTv] selects only the D-pad vs touch presentation.
 */
@Composable
fun Navigation(
    viewModel: HomeViewModel,
    isTv: Boolean,
) {
    if (isTv) {
        TvNavigation(viewModel)
    } else {
        PhoneNavigation(viewModel)
    }
}
