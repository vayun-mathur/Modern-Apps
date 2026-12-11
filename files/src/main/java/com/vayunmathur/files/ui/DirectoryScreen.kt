package com.vayunmathur.files.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import com.vayunmathur.files.platform.FileBrowserItem
import com.vayunmathur.files.platform.FilesActions
import com.vayunmathur.files.platform.FilesUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMenu
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.SnackbarHost
import com.vayunmathur.library.ui.SnackbarHostState
import com.vayunmathur.library.ui.R as UiR

/**
 * The directory browser, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 *
 * Dialogs are navigation destinations, not state held here: the `on…Request` callbacks ask
 * the host (the navigation layer in the live app) to push the matching dialog route.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DirectoryScreen(
    state: FilesUiState,
    actions: FilesActions,
    /** Owned by the binder, which is where the ViewModel's messages arrive. */
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    /** Opens the system folder picker for "unzip here"; needs an Activity. */
    onPickUnzipDestination: () -> Unit = {},
    /** Opens the navigation drawer. */
    onOpenDrawer: () -> Unit = {},
    onRenameRequest: (FileBrowserItem) -> Unit = {},
    onShowPropertiesRequest: (FileBrowserItem) -> Unit = {},
    onArchiveRequest: (initialName: String) -> Unit = {},
    onShowNewFolderRequest: () -> Unit = {},
    onShowNewFileRequest: () -> Unit = {},
) {
    val isReadOnly = state.zipPath != null
    val isCategory = state.categoryTitle != null
    // A category view lists files gathered from across storage, so structural edits
    // (new/paste/move/rename/archive) that target "here" don't apply.
    val canModifyHere = !isReadOnly && !isCategory

    DirectoryScreenCore(
        selectedPaths = state.selectedPaths,
        isSearchActive = state.isSearchActive,
        searchQuery = state.searchQuery,
        actions = actions,
        snackbarHostState = snackbarHostState,
        onOpenDrawer = onOpenDrawer,
        onRenameRequest = onRenameRequest,
        onShowPropertiesRequest = onShowPropertiesRequest,
        onArchiveRequest = onArchiveRequest,
        onShowNewFolderRequest = onShowNewFolderRequest,
        onShowNewFileRequest = onShowNewFileRequest,
        title = {
            DirectoryTitle(
                state = state,
                actions = actions,
                isCategory = isCategory,
                isReadOnly = isReadOnly,
            )
        },
        topActions = { onRename, onShowProperties, onArchive, onShowNewFolder, onShowNewFile ->
            DirectoryTopActions(
                state = state,
                actions = actions,
                canModifyHere = canModifyHere,
                isReadOnly = isReadOnly,
                onRename = onRename,
                onShowProperties = onShowProperties,
                onArchive = onArchive,
                onPickUnzipDestination = onPickUnzipDestination,
                onShowNewFolder = onShowNewFolder,
                onShowNewFile = onShowNewFile,
            )
        },
        body = { padding ->
            DirectoryBody(
                state = state,
                actions = actions,
                canModifyHere = canModifyHere,
                isReadOnly = isReadOnly,
                isCategory = isCategory,
                padding = padding,
            )
        },
    )
}

/**
 * Scaffold, search and Back handling for the directory browser.
 *
 * Only [selectedPaths], [isSearchActive] and [searchQuery] are read here: they are the
 * lowest common consumer for those flows (Back, the nav icon, the scaffold search field
 * and the sections). Every other flow is collected by the section composable that
 * consumes it — see the live binders in `DirectoryPage`. The stateless [DirectoryScreen]
 * above supplies the same slots from a [FilesUiState].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DirectoryScreenCore(
    selectedPaths: Set<FileBrowserItem>,
    isSearchActive: Boolean,
    searchQuery: String,
    actions: FilesActions,
    snackbarHostState: SnackbarHostState,
    onOpenDrawer: () -> Unit,
    onRenameRequest: (FileBrowserItem) -> Unit,
    onShowPropertiesRequest: (FileBrowserItem) -> Unit,
    onArchiveRequest: (initialName: String) -> Unit,
    onShowNewFolderRequest: () -> Unit,
    onShowNewFileRequest: () -> Unit,
    title: @Composable () -> Unit,
    topActions: @Composable (
        onRename: (FileBrowserItem) -> Unit,
        onShowProperties: (FileBrowserItem) -> Unit,
        onArchive: () -> Unit,
        onShowNewFolder: () -> Unit,
        onShowNewFile: () -> Unit,
    ) -> Unit,
    body: @Composable (padding: PaddingValues) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    // Hoisted so the desktop shortcut handler below can (re)focus the scaffold
    // search field; activating search also autofocuses it.
    val searchFocusRequester = remember { FocusRequester() }
    LaunchedEffect(isSearchActive) {
        if (isSearchActive) searchFocusRequester.requestFocus()
    }

    // Only the parts of Back that are not navigation. Folder, archive and category depth are back
    // stack entries now, so everything else has to fall through to the navigation host - swallowing
    // it here would also swallow the predictive-back gesture and its preview.
    BackHandler(isSearchActive || selectedPaths.isNotEmpty()) {
        if (isSearchActive) actions.setSearchActive(false) else actions.handleBack()
    }

    AppScaffold(
        modifier =
            Modifier
                .onPreviewKeyEvent { event ->
                    handleDirectoryKey(
                        event = event,
                        dialogOpen = false,
                        isSearchActive = isSearchActive,
                        hasSelection = selectedPaths.isNotEmpty(),
                        onFocusSearch = {
                            if (isSearchActive) {
                                searchFocusRequester.requestFocus()
                            } else {
                                actions.setSearchActive(true)
                            }
                        },
                        onSelectAll = { actions.selectAll() },
                        onClearSearch = { actions.setSearchActive(false) },
                        onClearSelection = { actions.clearSelection() },
                    )
                }.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    focusManager.clearFocus()
                    actions.clearSelection()
                },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        navigationIcon = {
            if (!isSearchActive && selectedPaths.isEmpty() && !LocalPermanentDrawerVisible.current) {
                IconButton(onClick = onOpenDrawer) { IconMenu() }
            }
        },
        title = title,
        // Screen-level search belongs to the scaffold: while active it renders the shared
        // field as the top bar (title replaced), with the query flowing to the view model.
        search =
            if (isSearchActive) {
                ScaffoldSearch(
                    query = searchQuery,
                    onQueryChange = { actions.setSearchQuery(it) },
                    placeholder = stringResource(UiR.string.search),
                    modifier = Modifier.focusRequester(searchFocusRequester),
                )
            } else {
                null
            },
        actions = {
            topActions(
                onRenameRequest,
                onShowPropertiesRequest,
                {
                    onArchiveRequest(
                        if (selectedPaths.size == 1) {
                            "${selectedPaths.first().name}.zip"
                        } else {
                            "archive.zip"
                        },
                    )
                },
                onShowNewFolderRequest,
                onShowNewFileRequest,
            )
        },
    ) { padding ->
        body(padding)
    }
}
