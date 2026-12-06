package com.vayunmathur.launcher.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.launcher.platform.TvHomeViewModel
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.NavBackStack

/**
 * TV navigation: Home plus the launcher's own Settings. Phone `Navigation`
 * is untouched — the two graphs share only the activity, never a back stack.
 */
@Composable
fun TvNavigation(
    viewModel: TvHomeViewModel,
    backStack: NavBackStack<TvRoute>,
) {
    MainNavigation(backStack) {
        entry<TvRoute.Home> {
            TvHomePage(
                viewModel = viewModel,
                onOpenSettings = { backStack.add(TvRoute.Settings) },
            )
        }
        entry<TvRoute.Settings> { TvSettingsPage(viewModel, backStack) }
    }
}
