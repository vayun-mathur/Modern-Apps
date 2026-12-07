package com.vayunmathur.home

import androidx.compose.runtime.Composable
import com.vayunmathur.home.platform.HomeViewModel
import com.vayunmathur.home.ui.PhoneNavigation
import com.vayunmathur.home.ui.TvNavigation

/**
 * Navigation host for both roles.
 *
 * The start destination is the role's home: the hub picker on a phone, the
 * hub status on a TV. Opening a hub or a device pushes a route carrying
 * its id; connection phases stay inside the ViewModel and never become
 * destinations. Role hosts live in ui/PhoneNavigation.kt and
 * ui/TvNavigation.kt.
 */
@Composable
fun Navigation(
    viewModel: HomeViewModel,
    isTv: Boolean,
) {
    if (isTv) {
        TvNavigation()
    } else {
        PhoneNavigation(viewModel)
    }
}
