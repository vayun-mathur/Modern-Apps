package com.vayunmathur.euicc

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.vayunmathur.euicc.platform.EuiccViewModel
import com.vayunmathur.euicc.ui.DeviceInfoScreen
import com.vayunmathur.euicc.ui.EuiccDetailPlaceholder
import com.vayunmathur.euicc.ui.EuiccHomeScreen
import com.vayunmathur.euicc.ui.EuiccLoadingScreen
import com.vayunmathur.euicc.ui.ProfileDetailScreen
import com.vayunmathur.euicc.ui.activationFlowEntries
import com.vayunmathur.euicc.ui.profileDialogEntries
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.rememberLoadingNavBackStack

@Composable
fun Navigation(
    viewModel: EuiccViewModel,
    start: Route? = null,
) {
    val hasLoaded by viewModel.hasLoaded.collectAsState()
    // A cross-app handoff (e.g. camera's "Add eSIM" or LPA universal link) lands mid-flow:
    // keep it above the loading/home root so back from the entry point reaches the profile list
    // instead of an empty stack once the initial eUICC read resolves in place.
    val extra =
        remember(start) {
            if (start == null || start == Route.Home || start == Route.Loading) {
                emptyList()
            } else {
                listOf(start)
            }
        }
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.Home },
            extra = extra,
        )

    fun finishActivation() {
        viewModel.clearDownload()
        backStack.reset(if (viewModel.hasLoaded.value) Route.Home else Route.Loading)
    }

    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            EuiccLoadingScreen()
        }
        entry<Route.Home>(
            metadata =
                ListPage(
                    detailPlaceholder = {
                        EuiccDetailPlaceholder(
                            state = viewModel.state,
                            onAddSim = { backStack.add(Route.AddSim) },
                            onDeviceInfo = {
                                backStack.pushOrReplace(Route.DeviceInfo) {
                                    it is Route.ProfileDetail || it is Route.DeviceInfo
                                }
                            },
                        )
                    },
                ),
        ) {
            EuiccHomeScreen(
                state = viewModel.state,
                backStack = backStack,
                onReload = viewModel::reload,
                onAddSim = { backStack.add(Route.AddSim) },
            )
        }
        // Morph: the tapped row's profile name travels up into the app bar here.
        entry<Route.ProfileDetail>(metadata = ListDetailPage() + MorphPage()) { route ->
            ProfileDetailScreen(iccid = route.iccid, state = viewModel.state, backStack = backStack)
        }
        entry<Route.DeviceInfo>(metadata = ListDetailPage()) {
            DeviceInfoScreen(
                state = viewModel.state,
                backStack = backStack,
                onRemoveNotification = viewModel::removeNotification,
            )
        }
        profileDialogEntries(viewModel, backStack)
        activationFlowEntries(viewModel, backStack, ::finishActivation)
    }
}
