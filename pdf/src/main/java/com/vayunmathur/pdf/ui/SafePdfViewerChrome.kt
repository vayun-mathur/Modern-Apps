package com.vayunmathur.pdf.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.DrawerState
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconKeyboardArrowDown
import com.vayunmathur.library.ui.IconKeyboardArrowUp
import com.vayunmathur.library.ui.IconLock
import com.vayunmathur.library.ui.IconMenu
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.IconRedact
import com.vayunmathur.library.ui.IconRedo
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.IconUndo
import com.vayunmathur.library.ui.IconVisible
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.SmallFloatingActionButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.pdf.R
import kotlinx.coroutines.launch

/**
 * App chrome around the page viewer: search bar, actions, bottom edit bar,
 * polyline FAB, wide-layout switch (permanent side outline or side edit tools
 * on expanded windows), and the modal outline drawer on compact/medium windows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SafePdfViewerChrome(
    state: SafePdfViewerState,
    bundle: SafePdfDocumentBundle,
    scroll: SafePdfScrollState,
    zoom: SafePdfZoomState,
    drawerState: DrawerState,
    outlineState: PdfOutlineState,
    pageViewer: @Composable (Modifier) -> Unit,
    searchFocus: FocusRequester,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onSaveInPlace: () -> Unit,
    onSaveCopyName: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val document = bundle.document
    val expanded = isExpandedWidth()
    // Expanded edit mode moves the toolbar into the wide layout's side panel.
    // Expanded reading mode shows the document outline permanently in the side panel.
    val showExpandedEdit = expanded && state.editMode
    val showExpandedOutline = expanded && !state.editMode && bundle.outline.isNotEmpty()

    val outlineDesc = stringResource(R.string.outline)
    val caseSensitiveDesc = stringResource(R.string.case_sensitive_search)
    val prevMatchDesc = stringResource(R.string.previous_match)
    val nextMatchDesc = stringResource(R.string.next_match)
    val noMatchesDesc = stringResource(R.string.no_matches)
    val encryptDesc = stringResource(R.string.encrypt_with_password)
    val applyRedactionsDesc = stringResource(R.string.apply_redactions)
    val editModeDesc = stringResource(if (state.editMode) R.string.exit_edit_mode else R.string.enter_edit_mode)
    val sharePdfDesc = stringResource(R.string.share_pdf)
    val discardDrawingDesc = stringResource(R.string.discard_drawing)
    val finishDrawingDesc = stringResource(R.string.finish_drawing)

    PdfOutlineDrawer(
        outline = bundle.outline,
        drawerState = drawerState,
        onSelectPage = { page ->
            scope.launch {
                if (page >= 0) scroll.scrollToPage(page, zoom.zoom)
                outlineState.closeDrawer()
            }
        },
    ) {
        AppScaffold(
            modifier = Modifier.fillMaxSize(),
            title = {
                val labels = bundle.pageLabels.ifEmpty { state.pageLabels }
                if (!state.searching && labels.isNotEmpty()) {
                    PdfTopBarPageLabel(scroll, state.pageCount, labels)
                }
            },
            search =
                if (state.searching) {
                    ScaffoldSearch(
                        query = state.query,
                        onQueryChange = { state.query = it },
                        placeholder = stringResource(R.string.search),
                        modifier = Modifier.focusRequester(searchFocus),
                    )
                } else {
                    null
                },
            navigationIcon = {
                if (state.searching) {
                    IconNavigation {
                        state.searching = false
                        state.query = ""
                    }
                } else if (bundle.outline.isNotEmpty() && !showExpandedOutline) {
                    // The only place the drawer opens: explicit user action.
                    IconButton(
                        onClick = { outlineState.openDrawer() },
                        modifier = Modifier.semantics { contentDescription = outlineDesc },
                    ) { IconMenu() }
                } else {
                    IconNavigation { onBack() }
                }
            },
            actions = {
                if (state.searching) {
                    Row(
                        modifier =
                            Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .toggleable(
                                    value = state.caseSensitive,
                                    role = Role.Checkbox,
                                    onValueChange = { state.caseSensitive = it },
                                ).padding(horizontal = 4.dp)
                                .semantics(mergeDescendants = true) {
                                    contentDescription = caseSensitiveDesc
                                },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = state.caseSensitive, onCheckedChange = null)
                        Text(
                            stringResource(R.string.aa),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                        )
                    }
                    if (state.matches.isNotEmpty()) {
                        val matchSummary =
                            stringResource(R.string.search_match_position, state.matchIndex + 1, state.matches.size)
                        Text(
                            text = "${state.matchIndex + 1}/${state.matches.size}",
                            maxLines = 1,
                            modifier =
                                Modifier
                                    .padding(end = 8.dp)
                                    .semantics {
                                        liveRegion = LiveRegionMode.Polite
                                        contentDescription = matchSummary
                                    },
                        )
                        IconButton(
                            onClick = { if (state.matchIndex > 0) state.matchIndex-- },
                            enabled = state.matchIndex > 0,
                            modifier = Modifier.semantics { contentDescription = prevMatchDesc },
                        ) {
                            IconKeyboardArrowUp()
                        }
                        IconButton(
                            onClick = { if (state.matchIndex < state.matches.size - 1) state.matchIndex++ },
                            enabled = state.matchIndex < state.matches.size - 1,
                            modifier = Modifier.semantics { contentDescription = nextMatchDesc },
                        ) {
                            IconKeyboardArrowDown()
                        }
                    } else if (state.query.isNotBlank()) {
                        Text(
                            text = "0/0",
                            maxLines = 1,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier =
                                Modifier
                                    .padding(end = 8.dp)
                                    .semantics {
                                        liveRegion = LiveRegionMode.Polite
                                        contentDescription = noMatchesDesc
                                    },
                        )
                    }
                } else {
                    if (!state.editMode) {
                        IconButton({ state.searching = true }) { IconSearch() }
                        IconButton(
                            onClick = { state.showEncrypt = true },
                            modifier = Modifier.semantics { contentDescription = encryptDesc },
                        ) {
                            IconLock()
                        }
                    }
                    if (state.editMode) {
                        IconButton({ state.undo(document) }, enabled = state.undoStack.isNotEmpty()) {
                            IconUndo()
                        }
                        IconButton({ state.redo(document) }, enabled = state.redoStack.isNotEmpty()) {
                            IconRedo()
                        }
                    }
                    if (bundle.hasRedactions) {
                        IconButton(
                            onClick = { state.applyRedactions(document) },
                            modifier = Modifier.semantics { contentDescription = applyRedactionsDesc },
                        ) {
                            IconRedact()
                        }
                    }
                    IconButton(
                        onClick = { state.toggleEditMode(document) },
                        modifier = Modifier.semantics { contentDescription = editModeDesc },
                    ) {
                        if (state.editMode) IconVisible() else IconEdit()
                    }
                    if (state.undoStack.isNotEmpty() || state.nonUndoDirty) {
                        Box {
                            IconButton({ state.showSaveMenu = true }) { IconSave() }
                            DropdownMenu(
                                expanded = state.showSaveMenu,
                                onDismissRequest = { state.showSaveMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(R.string.pdf_save),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    onClick = {
                                        state.showSaveMenu = false
                                        onSaveInPlace()
                                    },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(R.string.save_as_u2026),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    onClick = {
                                        state.showSaveMenu = false
                                        onSaveCopyName("edited.pdf")
                                    },
                                )
                            }
                        }
                    } else {
                        IconButton(
                            onClick = { onShare() },
                            modifier = Modifier.semantics { contentDescription = sharePdfDesc },
                        ) { IconShare() }
                    }
                }
            },
            bottomBar = {
                // Expanded edit mode hosts the toolbar in the wide layout's side
                // panel instead, so the bottom bar is hidden there.
                if (state.editMode && !showExpandedEdit) {
                    SafePdfEditToolbarPane(state, document)
                }
            },
            floatingActionButton = {
                val draft = state.polyDraft
                if (state.editMode && draft != null) {
                    Column {
                        SmallFloatingActionButton(
                            onClick = { state.polyDraft = null },
                            modifier = Modifier.semantics { contentDescription = discardDrawingDesc },
                        ) {
                            IconClose()
                        }
                        Spacer(Modifier.padding(4.dp))
                        FloatingActionButton(
                            onClick = { state.commitPoly(document) },
                            modifier = Modifier.semantics { contentDescription = finishDrawingDesc },
                        ) { IconCheck() }
                    }
                }
            },
        ) { innerPadding ->
            when {
                showExpandedEdit -> {
                    PdfViewerWideLayout(
                        viewer = { pageViewer(Modifier.fillMaxSize()) },
                        tools = { SafePdfEditToolbarPane(state, document, vertical = true) },
                        modifier = Modifier.padding(innerPadding),
                    )
                }
                showExpandedOutline -> {
                    PdfViewerWideLayout(
                        viewer = { pageViewer(Modifier.fillMaxSize()) },
                        tools = {
                            PdfOutlinePane(
                                outline = bundle.outline,
                                onSelectPage = { page ->
                                    if (page >= 0) scroll.scrollToPage(page, zoom.zoom)
                                },
                                showStartDivider = true,
                            )
                        },
                        modifier = Modifier.padding(innerPadding),
                    )
                }
                else -> {
                    Box(
                        Modifier
                            .padding(innerPadding)
                            .fillMaxSize(),
                    ) {
                        pageViewer(Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}
