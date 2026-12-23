package com.vayunmathur.pdf.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.DrawerState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconKeyboardArrowDown
import com.vayunmathur.library.ui.IconKeyboardArrowUp
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.SmallFloatingActionButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.pdf.R
import kotlinx.coroutines.launch

/**
 * App chrome around the page viewer: transparent floating top bar
 * ([SafePdfViewerTopBarOverlay]) over full-bleed PDF content during reading and
 * editing, scaffold-owned [ScaffoldSearch] top bar while searching, bottom edit
 * bar, polyline FAB, wide-layout switch (permanent side outline or side edit
 * tools on expanded windows), and the modal outline drawer on compact/medium
 * windows.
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

    val discardDrawingDesc = stringResource(R.string.discard_drawing)
    val finishDrawingDesc = stringResource(R.string.finish_drawing)

    // Keep the page viewer subcomposition alive when switching between the
    // transparent overlay reading/editing chrome and the ScaffoldSearch chrome.
    val latestPageViewer by rememberUpdatedState(pageViewer)
    val viewerSlot =
        remember {
            movableContentOf<Modifier> { mod ->
                latestPageViewer(mod)
            }
        }

    val bottomBar: @Composable () -> Unit = {
        // Expanded edit mode hosts the toolbar in the wide layout's side
        // panel instead, so the bottom bar is hidden there.
        if (state.editMode && !showExpandedEdit) {
            SafePdfEditToolbarPane(state, document)
        }
    }

    val floatingActionButton: @Composable () -> Unit = {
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
    }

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
        if (state.searching) {
            if (scroll.topPaddingPx != 0f) scroll.topPaddingPx = 0f
            AppScaffold(
                modifier = Modifier.fillMaxSize(),
                title = {},
                search =
                    ScaffoldSearch(
                        query = state.query,
                        onQueryChange = { state.query = it },
                        placeholder = stringResource(R.string.search),
                        modifier = Modifier.focusRequester(searchFocus),
                    ),
                navigationIcon = {
                    IconNavigation {
                        state.searching = false
                        state.query = ""
                    }
                },
                actions = { SafePdfSearchBarActions(state) },
                bottomBar = bottomBar,
                floatingActionButton = floatingActionButton,
            ) { innerPadding ->
                ViewerBodyLayout(
                    innerPadding = innerPadding,
                    fullBleedTop = false,
                    showExpandedEdit = showExpandedEdit,
                    showExpandedOutline = showExpandedOutline,
                    state = state,
                    bundle = bundle,
                    scroll = scroll,
                    zoom = zoom,
                    viewer = { viewerSlot(Modifier.fillMaxSize()) },
                )
            }
        } else {
            AppScaffold(
                modifier = Modifier.fillMaxSize(),
                topBar = {},
                bottomBar = bottomBar,
                floatingActionButton = floatingActionButton,
            ) { innerPadding ->
                val overlayTopPadding =
                    innerPadding.calculateTopPadding() + VIEWER_OVERLAY_TOP_BAR_HEIGHT
                val topPaddingPx = with(LocalDensity.current) { overlayTopPadding.toPx() }
                if (scroll.topPaddingPx != topPaddingPx) scroll.topPaddingPx = topPaddingPx
                ViewerBodyLayout(
                    innerPadding = innerPadding,
                    fullBleedTop = true,
                    showExpandedEdit = showExpandedEdit,
                    showExpandedOutline = showExpandedOutline,
                    state = state,
                    bundle = bundle,
                    scroll = scroll,
                    zoom = zoom,
                    viewer = {
                        Box(Modifier.fillMaxSize()) {
                            viewerSlot(Modifier.fillMaxSize())
                            SafePdfViewerTopBarOverlay(
                                state = state,
                                bundle = bundle,
                                scroll = scroll,
                                outlineState = outlineState,
                                showExpandedOutline = showExpandedOutline,
                                onBack = onBack,
                                onShare = onShare,
                                onSaveInPlace = onSaveInPlace,
                                onSaveCopyName = onSaveCopyName,
                                modifier = Modifier.align(Alignment.TopCenter),
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun ViewerBodyLayout(
    innerPadding: PaddingValues,
    fullBleedTop: Boolean,
    showExpandedEdit: Boolean,
    showExpandedOutline: Boolean,
    state: SafePdfViewerState,
    bundle: SafePdfDocumentBundle,
    scroll: SafePdfScrollState,
    zoom: SafePdfZoomState,
    viewer: @Composable () -> Unit,
) {
    val layoutDirection = LocalLayoutDirection.current
    val topInset = innerPadding.calculateTopPadding()
    val startInset = innerPadding.calculateStartPadding(layoutDirection)
    val endInset = innerPadding.calculateEndPadding(layoutDirection)
    val bottomInset = innerPadding.calculateBottomPadding()
    val bodyModifier =
        if (fullBleedTop) {
            Modifier.padding(start = startInset, end = endInset, bottom = bottomInset)
        } else {
            Modifier.padding(innerPadding)
        }
    val sideTopPadding = if (fullBleedTop) topInset else 0.dp

    when {
        showExpandedEdit -> {
            PdfViewerWideLayout(
                viewer = { viewer() },
                tools = {
                    SafePdfEditToolbarPane(
                        state = state,
                        document = bundle.document,
                        vertical = true,
                        topPadding = sideTopPadding,
                    )
                },
                modifier = bodyModifier,
            )
        }
        showExpandedOutline -> {
            PdfViewerWideLayout(
                viewer = { viewer() },
                tools = {
                    PdfOutlinePane(
                        outline = bundle.outline,
                        onSelectPage = { page ->
                            if (page >= 0) scroll.scrollToPage(page, zoom.zoom)
                        },
                        showStartDivider = true,
                        topPadding = sideTopPadding,
                    )
                },
                modifier = bodyModifier,
            )
        }
        else -> {
            Box(bodyModifier.fillMaxSize()) {
                viewer()
            }
        }
    }
}

@Composable
private fun RowScope.SafePdfSearchBarActions(state: SafePdfViewerState) {
    val caseSensitiveDesc = stringResource(R.string.case_sensitive_search)
    val prevMatchDesc = stringResource(R.string.previous_match)
    val nextMatchDesc = stringResource(R.string.next_match)
    val noMatchesDesc = stringResource(R.string.no_matches)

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
}
