package com.vayunmathur.logviewer.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.appBarScrollBehavior
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.logviewer.R
import com.vayunmathur.logviewer.domain.LogDocument
import com.vayunmathur.logviewer.platform.ExtraAction
import com.vayunmathur.logviewer.platform.LogViewerActions
import com.vayunmathur.logviewer.platform.LogViewerUiState
import com.vayunmathur.logviewer.ui.components.LogLineList
import com.vayunmathur.logviewer.ui.components.LogcatFilterSidePanel
import com.vayunmathur.logviewer.ui.components.LogcatTopBarControls
import com.vayunmathur.logviewer.ui.components.ShareFabMenu
import com.vayunmathur.logviewer.ui.components.StackTraceSidePanel
import com.vayunmathur.logviewer.ui.dialogs.StackTraceDialog

/**
 * The one screen: a log, the actions that operate on it, and the filters that produced it.
 *
 * Stateless, so both entry points render it from their own [LogViewerUiState] and nothing about a
 * crash report or a logcat dump is baked into the layout.
 *
 * On expanded windows (large tablets, foldables, desktop), logcat shows a filter and text-size side
 * panel beside the log, save failures show a stack trace side panel beside the log, and single-pane
 * error reports stay constrained inside [DesktopMaxWidthContainer].
 */
@Composable
internal fun LogViewerScreen(
    state: LogViewerUiState,
    actions: LogViewerActions,
    onShowFilter: () -> Unit,
    snackbarHost: (@Composable () -> Unit)? = null,
    shareMenuInitiallyOpen: Boolean = false,
) {
    val scrollBehavior = appBarScrollBehavior()
    val listState = rememberLazyListState()
    val messenger = rememberMessenger()
    val unableToOpenFile = stringResource(R.string.toast_unable_to_open_file)
    val expanded = isExpandedWidth()
    val showFilterSidePanel = expanded && state.logcat != null && state.stackTrace == null

    val save =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument(LogDocument.MIME_TYPE),
        ) { uri -> if (uri != null) actions.save(uri) }

    // A log is read from the end, so that is where it opens, and where a filter change lands. Only
    // for logcat: a stack trace is read from the top.
    LaunchedEffect(state.lines) {
        if (state.kind.scrollToBottom && state.lines.isNotEmpty()) {
            listState.scrollToItem(state.lines.lastIndex)
        }
    }

    AppScaffold(
        isRefreshing = state.loading || state.refreshing,
        refreshEnabled = false,
        title = state.title,
        scrollBehavior = scrollBehavior,
        actions = {
            val logcat = state.logcat
            if (!state.loading && !state.unavailable && logcat != null && !showFilterSidePanel) {
                LogcatTopBarControls(
                    logcat = logcat,
                    actions = actions,
                    onShowFilter = onShowFilter,
                )
            }
        },
        floatingActionButton = {
            if (!state.loading && !state.unavailable) {
                ShareFabMenu(
                    onCopy = actions::copy,
                    onShare = actions::share,
                    onSave = {
                        try {
                            save.launch(state.snapshotFileName)
                        } catch (e: ActivityNotFoundException) {
                            Log.error(TAG, "no document picker available", e)
                            messenger.show(unableToOpenFile)
                        } catch (e: SecurityException) {
                            Log.error(TAG, "document picker permission denied", e)
                            messenger.show(unableToOpenFile)
                        }
                    },
                    initiallyOpen = shareMenuInitiallyOpen,
                )
            }
        },
        snackbarHost = snackbarHost,
        bottomBar = {
            if (!state.loading &&
                !state.unavailable &&
                (state.showReportButton || state.extraActions.isNotEmpty())
            ) {
                BottomActions(state, actions)
            }
        },
    ) { scaffoldPadding ->
        val layoutDirection = LocalLayoutDirection.current
        // Room under the last line for the FAB, so the newest log line is never hidden behind it.
        val padding =
            PaddingValues(
                start = scaffoldPadding.calculateStartPadding(layoutDirection),
                top = scaffoldPadding.calculateTopPadding(),
                end = scaffoldPadding.calculateEndPadding(layoutDirection),
                bottom = scaffoldPadding.calculateBottomPadding() + FAB_CLEARANCE,
            )
        LogViewerBody(
            state = state,
            actions = actions,
            expanded = expanded,
            showFilterSidePanel = showFilterSidePanel,
            listState = listState,
            scaffoldPadding = scaffoldPadding,
            contentPadding = padding,
            onShowFilter = onShowFilter,
        )
    }

    val stackTrace = state.stackTrace
    // On expanded widths the trace is already showing in the side panel next to
    // the log; the dialog is only for compact windows where there is no room.
    if (stackTrace != null && !expanded) {
        StackTraceDialog(
            stackTrace = stackTrace,
            onCopy = actions::copyStackTrace,
            onDismiss = actions::dismissStackTrace,
        )
    }
}

@Composable
private fun LogViewerBody(
    state: LogViewerUiState,
    actions: LogViewerActions,
    expanded: Boolean,
    showFilterSidePanel: Boolean,
    listState: LazyListState,
    scaffoldPadding: PaddingValues,
    contentPadding: PaddingValues,
    onShowFilter: () -> Unit,
) {
    when {
        state.loading -> Unit

        state.unavailable -> {
            val messageRes = state.unavailableMessageRes
            // A failure with no message is already closing the window (see LogViewerPage).
            if (messageRes != null) {
                ErrorState(
                    title = stringResource(messageRes),
                    modifier = Modifier.padding(scaffoldPadding),
                )
            }
        }

        expanded && state.stackTrace != null ->
            Row(
                modifier = Modifier.fillMaxSize().padding(contentPadding),
            ) {
                LogOrEmptyPane(
                    state = state,
                    listState = listState,
                    contentPadding = PaddingValues(0.dp),
                    onZoom = actions::zoom,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                StackTraceSidePanel(
                    stackTrace = state.stackTrace,
                    onCopy = actions::copyStackTrace,
                    onDismiss = actions::dismissStackTrace,
                    modifier =
                        Modifier
                            .widthIn(min = STACK_TRACE_MIN_WIDTH, max = STACK_TRACE_MAX_WIDTH)
                            .fillMaxWidth(0.4f)
                            .fillMaxHeight(),
                )
            }

        showFilterSidePanel && state.logcat != null ->
            Row(
                modifier = Modifier.fillMaxSize().padding(contentPadding),
            ) {
                LogcatFilterSidePanel(
                    filters = state.logcat,
                    fontSizeSp = state.fontSizeSp,
                    onShowFilter = onShowFilter,
                    onClearFilter = { actions.setFilter("") },
                    onSelectLevel = actions::setLevel,
                    onSetBuffers = actions::setBuffers,
                    onZoom = actions::zoom,
                    modifier = Modifier.width(FILTER_PANEL_WIDTH).fillMaxHeight(),
                )
                LogOrEmptyPane(
                    state = state,
                    listState = listState,
                    contentPadding = PaddingValues(0.dp),
                    onZoom = actions::zoom,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }

        state.lines.isEmpty() ->
            EmptyState(
                title = stringResource(R.string.empty_log),
                modifier = Modifier.padding(contentPadding).semantics { liveRegion = LiveRegionMode.Polite },
            )

        expanded ->
            DesktopMaxWidthContainer(maxWidth = EXPANDED_LOG_MAX_WIDTH) {
                LogLineList(
                    lines = state.lines,
                    kind = state.kind,
                    fontSizeSp = state.fontSizeSp,
                    listState = listState,
                    contentPadding = contentPadding,
                    onZoom = actions::zoom,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

        else ->
            LogLineList(
                lines = state.lines,
                kind = state.kind,
                fontSizeSp = state.fontSizeSp,
                listState = listState,
                contentPadding = contentPadding,
                onZoom = actions::zoom,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
    }
}

@Composable
private fun LogOrEmptyPane(
    state: LogViewerUiState,
    listState: LazyListState,
    contentPadding: PaddingValues,
    onZoom: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.lines.isEmpty()) {
        EmptyState(
            title = stringResource(R.string.empty_log),
            modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    } else {
        LogLineList(
            lines = state.lines,
            kind = state.kind,
            fontSizeSp = state.fontSizeSp,
            listState = listState,
            contentPadding = contentPadding,
            onZoom = onZoom,
            modifier = modifier.padding(horizontal = 16.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BottomActions(
    state: LogViewerUiState,
    actions: LogViewerActions,
) {
    Box(
        modifier = Modifier.fillMaxWidth().navigationBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        FlowRow(
            modifier = Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.showReportButton) {
                Button(onClick = actions::report) {
                    Text(stringResource(R.string.action_report), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            for (extra in state.extraActions) {
                Button(onClick = { actions.perform(extra) }) {
                    Text(stringResource(extra.labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private const val TAG = "LogViewerScreen"
private val FAB_CLEARANCE = 88.dp
private val FILTER_PANEL_WIDTH = 280.dp
private val STACK_TRACE_MIN_WIDTH = 320.dp
private val STACK_TRACE_MAX_WIDTH = 480.dp
private val EXPANDED_LOG_MAX_WIDTH = 960.dp

private val ExtraAction.labelRes: Int
    get() =
        when (this) {
            ExtraAction.MoreInfo -> R.string.action_more_info
            ExtraAction.ShowAppLog -> R.string.action_show_log
        }
