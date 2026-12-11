package com.vayunmathur.logviewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.ResultEffect
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.logviewer.R
import com.vayunmathur.logviewer.Route
import com.vayunmathur.logviewer.platform.LogViewerActions
import com.vayunmathur.logviewer.platform.LogViewerViewModel
import com.vayunmathur.logviewer.platform.LogcatReader
import com.vayunmathur.logviewer.ui.dialogs.TextInputDialog
import kotlinx.coroutines.launch

/** Result key: the filter dialog confirmed a new regex; the value is a [String]. */
const val RESULT_SET_FILTER = "logviewer.set-filter"

/**
 * Binds [LogViewerViewModel] to [LogViewerScreen] inside the viewer's navigation host.
 *
 * Also owns the one thing the screen cannot decide: when there is nothing to show and no reason to
 * give, the window closes rather than sitting there empty. That is the app being replaced's
 * `finishAndRemoveTask()`, and it matters that it removes the task - with
 * `documentLaunchMode="always"` a merely-finished activity would leave an empty card in Recents.
 *
 * The filter editor is a dialog destination ([Route.SetFilterDialog]), not screen state: the
 * search action pushes it with the current regex in the route, and its confirmed value returns
 * through the nav result registry ([RESULT_SET_FILTER]).
 */
@Composable
internal fun LogViewerPage(
    viewModel: LogViewerViewModel,
    actions: LogViewerActions,
    onFinish: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val hasLoaded by viewModel.hasLoaded.collectAsState()

    LaunchedEffect(state.unavailable, state.unavailableMessageRes) {
        if (state.unavailable && state.unavailableMessageRes == null) onFinish()
    }

    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.Viewer },
        )
    // XR: spatial panel on headsets, direct render everywhere else. This
    // page hosts the navigation for both entry activities, so one wrap
    // covers every viewer surface.
    SpatialAppHost {
        MainNavigation(backStack) {
            entry<Route.Loading>(metadata = LoadingPage()) {
                LogViewerLoadingScreen()
            }
            entry<Route.Viewer> {
                ResultEffect<String>(RESULT_SET_FILTER) { actions.setFilter(it) }
                LogViewerScreen(
                    state = state,
                    actions = actions,
                    onShowFilter = {
                        backStack.add(Route.SetFilterDialog(state.logcat?.filterRegex.orEmpty()))
                    },
                )
            }
            entry<Route.SetFilterDialog>(metadata = DialogPage()) { route ->
                val scope = rememberCoroutineScope()
                val registry = LocalNavResultRegistry.current
                val invalidRegexMessage = stringResource(R.string.error_invalid_filter_regex)
                TextInputDialog(
                    title = stringResource(R.string.set_filter),
                    initialText = route.initialFilter,
                    onConfirm = { confirmed ->
                        scope.launch {
                            registry.dispatchResult(RESULT_SET_FILTER, confirmed)
                            backStack.pop()
                        }
                    },
                    onDismiss = { backStack.pop() },
                    singleLine = true,
                    hint = stringResource(R.string.set_filter_editor_hint),
                    validator = { input ->
                        if (LogcatReader.isValidFilterRegex(input)) null else invalidRegexMessage
                    },
                )
            }
        }
    }
}
