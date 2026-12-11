package com.vayunmathur.code.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.code.R
import com.vayunmathur.code.platform.CodeActions
import com.vayunmathur.code.platform.CodeUiState
import com.vayunmathur.code.platform.TabUiState
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * Two editor panes side by side (or stacked when narrow). Each pane edits its own tab and reports
 * focus via [CodeActions.focusPane], so the shared toolbar/find/navigation act on the focused pane.
 * The find bar is shown in whichever pane currently holds focus.
 */
@Composable
internal fun SplitEditors(
    state: CodeUiState,
    actions: CodeActions,
    primary: TabUiState,
    secondary: TabUiState,
    showFind: Boolean,
    onCloseFind: () -> Unit,
    initialQuery: String,
    modifier: Modifier = Modifier,
) {
    val focusSecondary = state.focusedSecondary
    BoxWithConstraints(modifier) {
        val wide = maxWidth >= 640.dp
        val primaryPane: @Composable (Modifier) -> Unit = { paneModifier ->
            Column(paneModifier) {
                PaneHeader(primary.name, onClose = null)
                CodeEditor(
                    tab = primary,
                    actions = actions,
                    softWrap = state.softWrap,
                    fontSize = state.fontSize,
                    showFind = showFind && !focusSecondary,
                    onCloseFind = onCloseFind,
                    modifier = Modifier.weight(1f),
                    initialQuery = initialQuery,
                    completions = state.completions,
                    showCompletions = state.showCompletions && !focusSecondary,
                    editorTheme = state.editorTheme,
                    secondaryPane = false,
                    diagnostics = state.diagnostics,
                )
            }
        }
        val secondaryPane: @Composable (Modifier) -> Unit = { paneModifier ->
            Column(paneModifier) {
                PaneHeader(secondary.name, onClose = { actions.toggleSplit() })
                CodeEditor(
                    tab = secondary,
                    actions = actions,
                    softWrap = state.softWrap,
                    fontSize = state.fontSize,
                    showFind = showFind && focusSecondary,
                    onCloseFind = onCloseFind,
                    modifier = Modifier.weight(1f),
                    editorTheme = state.editorTheme,
                    secondaryPane = true,
                    onValueChangeOverride = actions::onSecondaryEditorChange,
                )
            }
        }
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                primaryPane(Modifier.weight(1f).fillMaxHeight())
                Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outline))
                secondaryPane(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                primaryPane(Modifier.weight(1f).fillMaxWidth())
                HorizontalDivider()
                secondaryPane(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

/** A thin header above a split pane: the file name, plus an optional close (secondary) button. */
@Composable
internal fun PaneHeader(
    name: String,
    onClose: (() -> Unit)?,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            name,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium,
        )
        if (onClose != null) {
            val closeSplitCd = stringResource(R.string.close_split_view)
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(48.dp).semantics { contentDescription = closeSplitCd },
            ) {
                IconClose(Modifier.size(16.dp).clearAndSetSemantics {})
            }
        }
    }
}
