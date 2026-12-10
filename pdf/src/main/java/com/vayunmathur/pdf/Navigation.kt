package com.vayunmathur.pdf

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.DetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.pdf.platform.PdfViewModel
import com.vayunmathur.pdf.ui.CutGlueScreen
import com.vayunmathur.pdf.ui.InitialScreen
import com.vayunmathur.pdf.ui.PdfLoadingScreen
import com.vayunmathur.pdf.ui.SafePdfViewerScreen
import com.vayunmathur.pdf.ui.captureEntries

/**
 * Navigation host for the PDF app: startup loading, home, the viewer, capture
 * (with its page-preview and crop destinations), and cut-and-glue.
 *
 * Plain launches start on [Route.Loading] via [rememberLoadingNavBackStack]
 * until [PdfViewModel.hasLoaded] flips true, then resolve in place to
 * [Route.Home]. A document handed in by an external VIEW intent starts as the
 * viewer destination stacked over the root so the file opens immediately while
 * the root resolves underneath; leaving that viewer finishes the host because
 * the caller owns the document task, while documents opened or captured in-app
 * return to home.
 */
@Composable
fun Navigation(
    viewModel: PdfViewModel,
    initialRoute: Route = Route.Home,
    externalRoute: Route? = null,
    onExternalRouteConsumed: () -> Unit = {},
    startedWithIntent: Boolean = false,
    onFinish: () -> Unit = {},
) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val initialExtra = remember(initialRoute) {
        if (initialRoute == Route.Home || initialRoute == Route.Loading) {
            emptyList()
        } else {
            listOf(initialRoute)
        }
    }
    val backStack = rememberLoadingNavBackStack<Route>(
        loading = Route.Loading,
        ready = hasLoaded,
        target = { Route.Home },
        extra = initialExtra,
    )

    LaunchedEffect(externalRoute) {
        val route = externalRoute ?: return@LaunchedEffect
        val root = if (hasLoaded) Route.Home else Route.Loading
        backStack.reset(root, route)
        onExternalRouteConsumed()
    }

    // Leaving capture for home (or for the finished document) drops the
    // in-memory page list, as the old CapturePdfScreen dispose did.
    fun leaveCapture() {
        viewModel.clearCapturedImages()
        backStack.pop()
    }

    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            PdfLoadingScreen()
        }
        entry<Route.Home>(metadata = ListPage()) {
            val filePickerLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument(),
            ) { uri ->
                uri?.let { backStack.add(Route.Viewer(it.toString())) }
            }
            InitialScreen(
                onOpenPdf = { filePickerLauncher.launch(arrayOf("application/pdf")) },
                onCapturePdf = { backStack.add(Route.Capture) },
                onCutGlue = { backStack.add(Route.CutGlue) },
            )
        }
        entry<Route.Viewer>(metadata = DetailPage()) { route ->
            SafePdfViewerScreen(
                uri = route.uri.toUri(),
                onBack = {
                    if (startedWithIntent) onFinish() else backStack.pop()
                },
            )
        }
        captureEntries(viewModel, backStack, leaveCapture = { leaveCapture() })
        entry<Route.CutGlue>(metadata = DetailPage()) {
            CutGlueScreen(onBack = { backStack.pop() })
        }
    }
}
