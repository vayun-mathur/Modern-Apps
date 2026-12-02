package com.vayunmathur.office.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import com.vayunmathur.library.ui.odf.OdfDocument
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.office.Route
import com.vayunmathur.office.platform.OfficeViewModel
import com.vayunmathur.office.platform.deleteOnlineDocument
import com.vayunmathur.office.ui.dialogs.DeleteOnlineDocumentDialogContent
import com.vayunmathur.office.ui.dialogs.GoToSlideDialogContent
import com.vayunmathur.office.ui.dialogs.SlideshowDialogContent
import kotlinx.coroutines.launch

/** Result key: the go-to-slide dialog chose a zero-based slide index (Int). */
const val RESULT_GO_TO_SLIDE = "office.go-to-slide"

/** Result key: the slideshow's current/final zero-based slide index (Int). */
const val RESULT_SLIDESHOW_SLIDE = "office.slideshow-slide"

/** Dialog destinations for office: DialogPage routes with stateless contents. */
internal fun EntryProviderScope<Route>.officeDialogEntries(
    backStack: NavBackStack<Route>,
    viewModel: OfficeViewModel,
) {
    entry<Route.DeleteOnlineDocumentDialog>(metadata = DialogPage()) { route ->
        DeleteOnlineDocumentDialogContent(
            title = route.title,
            owner = route.owner,
            onDismiss = { backStack.pop() },
            onConfirm = {
                backStack.pop()
                viewModel.deleteOnlineDocument(route.docId)
            },
        )
    }
    entry<Route.GoToSlideDialog>(metadata = DialogPage()) { route ->
        GoToSlideDialogHost(backStack, route)
    }
    entry<Route.SlideshowDialog>(metadata = DialogPage()) { route ->
        SlideshowDialogHost(backStack, viewModel, route)
    }
}

@Composable
private fun GoToSlideDialogHost(backStack: NavBackStack<Route>, route: Route.GoToSlideDialog) {
    val registry = LocalNavResultRegistry.current
    val scope = rememberCoroutineScope()
    GoToSlideDialogContent(
        total = route.total,
        onDismiss = { backStack.pop() },
        onGo = { index ->
            scope.launch { registry.dispatchResult(RESULT_GO_TO_SLIDE, index) }
        },
    )
}

@Composable
private fun SlideshowDialogHost(
    backStack: NavBackStack<Route>,
    viewModel: OfficeViewModel,
    route: Route.SlideshowDialog,
) {
    val registry = LocalNavResultRegistry.current
    val scope = rememberCoroutineScope()
    val state by viewModel.state.collectAsState()
    val slides = (state as? OfficeViewModel.ViewState.Loaded)
        ?.document as? OdfDocument.Presentation
    if (slides == null || slides.slides.isEmpty()) return
    SlideshowDialogContent(
        slides = slides.slides,
        startIndex = route.startIndex,
        onSlideChange = { index ->
            scope.launch { registry.dispatchResult(RESULT_SLIDESHOW_SLIDE, index) }
        },
        onDismiss = { backStack.pop() },
    )
}
