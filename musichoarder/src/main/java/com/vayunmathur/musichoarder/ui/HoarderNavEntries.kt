package com.vayunmathur.musichoarder.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.musichoarder.Route
import com.vayunmathur.musichoarder.platform.HoarderAction
import com.vayunmathur.musichoarder.platform.HoarderViewModel
import com.vayunmathur.musichoarder.ui.dialogs.ClearCompletedDialog
import com.vayunmathur.musichoarder.ui.dialogs.PasteUrlDialog
import com.vayunmathur.musichoarder.ui.dialogs.TagEditorDialog

/** Registers startup loading and the four primary tab destinations. */
internal fun EntryProviderScope<Route>.registerHoarderTabEntries(
    backStack: NavBackStack<Route>,
    viewModel: HoarderViewModel,
    onAction: (HoarderAction) -> Unit,
) {
    val tabMeta = ListPage(detailPlaceholder = { HoarderDetailPlaceholder() }) + SiblingPage()
    entry<Route.Loading>(metadata = LoadingPage()) {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        HoarderTabsScreen(backStack, state, Route.Loading, onAction)
    }
    entry<Route.Discover>(metadata = tabMeta) {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        HoarderTabsScreen(backStack, state, Route.Discover, onAction)
    }
    entry<Route.Queue>(metadata = tabMeta) {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        HoarderTabsScreen(backStack, state, Route.Queue, onAction)
    }
    entry<Route.Library>(metadata = tabMeta) {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        HoarderTabsScreen(backStack, state, Route.Library, onAction)
    }
    entry<Route.Settings>(metadata = tabMeta) {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        HoarderTabsScreen(backStack, state, Route.Settings, onAction)
    }
}

/** Registers album, playlist, and artist detail destinations. */
internal fun EntryProviderScope<Route>.registerHoarderDetailEntries(
    backStack: NavBackStack<Route>,
    viewModel: HoarderViewModel,
    onAction: (HoarderAction) -> Unit,
) {
    entry<Route.CollectionDetail>(metadata = ListDetailPage()) { route ->
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        LaunchedEffect(route.browseId) {
            if (state.activeCollection?.browseId != route.browseId) {
                onAction(HoarderAction.OpenCollection(route.browseId, route.title, route.kind))
            }
        }
        CollectionDetailScreen(
            collection = state.activeCollection,
            fallbackTitle = route.title,
            isLoading = state.isLoadingCollection,
            errorMessage = state.collectionError,
            onAction = onAction,
            onBack = { backStack.pop() },
        )
    }
}

/** Registers all dialog routes (`DialogPage()` metadata). */
internal fun EntryProviderScope<Route>.registerHoarderDialogEntries(
    backStack: NavBackStack<Route>,
    viewModel: HoarderViewModel,
    onAction: (HoarderAction) -> Unit,
) {
    entry<Route.PasteUrlDialog>(metadata = DialogPage()) {
        PasteUrlDialog(
            onConfirm = { raw -> onAction(HoarderAction.PasteUrls(raw)) },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.TagEditorDialog>(metadata = DialogPage()) { route ->
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val track = state.findTrack(route.videoId)
        if (track != null) {
            TagEditorDialog(
                track = track,
                onSave = { edits -> onAction(HoarderAction.SaveTagEdits(edits)) },
                onDismiss = { backStack.pop() },
            )
        }
    }
    entry<Route.ClearCompletedDialog>(metadata = DialogPage()) {
        ClearCompletedDialog(
            onConfirm = { onAction(HoarderAction.ClearCompleted) },
            onDismiss = { backStack.pop() },
        )
    }
}
