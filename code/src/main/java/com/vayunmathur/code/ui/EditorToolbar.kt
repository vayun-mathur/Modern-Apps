package com.vayunmathur.code.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.code.R
import com.vayunmathur.code.platform.CodeActions
import com.vayunmathur.code.platform.CodeUiState
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconFindReplace
import com.vayunmathur.library.ui.IconFormatIndentIncrease
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconRedo
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconUndo
import com.vayunmathur.library.ui.IconWrapText
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OverflowMenu
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR

/** Horizontally scrollable strip of open tabs, each with a dirty indicator and close button. */
@Composable
internal fun TabStrip(
    state: CodeUiState,
    actions: CodeActions,
    onOpenDiscardTab: (Int) -> Unit = {},
) {
    val unsavedDesc = stringResource(R.string.unsaved_changes)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        state.tabs.forEachIndexed { index, tab ->
            val isSelected = index == state.currentIndex
            val background =
                if (isSelected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent
            val closeTabCd = stringResource(R.string.close_tab_cd, tab.name)
            Row(
                modifier =
                    Modifier
                        .heightIn(min = 48.dp)
                        .background(background)
                        .semantics {
                            selected = isSelected
                            if (tab.isDirty) stateDescription = unsavedDesc
                        }.clickable { actions.selectTab(index) }
                        .padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tab.name,
                    modifier = Modifier.widthIn(max = 180.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color =
                        if (isSelected) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )
                Spacer(Modifier.width(6.dp))
                if (tab.isDirty) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
                IconButton(
                    onClick = {
                        if (tab.isDirty) onOpenDiscardTab(index) else actions.closeTab(index)
                    },
                    modifier =
                        Modifier
                            .size(48.dp)
                            .semantics { contentDescription = closeTabCd },
                ) {
                    IconClose(Modifier.size(16.dp).clearAndSetSemantics {})
                }
            }
        }
    }
}

/** Undo/redo, save, find, soft-wrap, tab-insert, an overflow menu and a language indicator. */
@Composable
internal fun EditorToolbar(
    state: CodeUiState,
    actions: CodeActions,
    onToggleFind: () -> Unit,
    onGoToLine: () -> Unit = {},
    onOpenSearch: () -> Unit = {},
    onOpenGit: () -> Unit = {},
    onOpenTerminal: () -> Unit = {},
    onOpenPreview: () -> Unit = {},
    onOpenQuickOpen: () -> Unit = {},
    onOpenPalette: () -> Unit = {},
    onOpenOutline: () -> Unit = {},
    onResolveConflicts: () -> Unit = {},
    onOpenProblems: () -> Unit = {},
) {
    val tab = state.activeTab ?: return
    val wrapStateDesc = stringResource(if (state.softWrap) R.string.state_on else R.string.state_off)
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { actions.undo() }, enabled = tab.canUndo) { IconUndo() }
        IconButton(onClick = { actions.redo() }, enabled = tab.canRedo) { IconRedo() }
        IconButton(onClick = { actions.save() }, enabled = tab.isDirty) { IconSave() }
        IconButton(onClick = onToggleFind) { IconFindReplace() }
        IconButton(
            onClick = { actions.toggleSoftWrap() },
            modifier = Modifier.semantics { stateDescription = wrapStateDesc },
        ) {
            IconWrapText(
                tint =
                    if (state.softWrap) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        }
        IconButton(onClick = { actions.insertText(" ".repeat(state.tabWidth)) }) { IconFormatIndentIncrease() }
        OverflowMenu(icon = { IconMoreVert() }) {
            Item(text = stringResource(R.string.command_palette)) { onOpenPalette() }
            Item(text = stringResource(R.string.quick_open)) { onOpenQuickOpen() }
            Item(text = stringResource(R.string.go_to_symbol)) { onOpenOutline() }
            Item(text = stringResource(R.string.go_to_line)) { onGoToLine() }
            Item(text = stringResource(R.string.toggle_comment)) { actions.toggleComment() }
            Item(text = stringResource(R.string.duplicate_line)) { actions.duplicateLine() }
            Item(text = stringResource(R.string.move_line_up)) { actions.moveLineUp() }
            Item(text = stringResource(R.string.move_line_down)) { actions.moveLineDown() }
            Item(text = stringResource(R.string.delete_line)) { actions.deleteLine() }
            Item(text = stringResource(R.string.search_in_project)) { onOpenSearch() }
            Item(text = stringResource(R.string.source_control)) { onOpenGit() }
            Item(text = stringResource(R.string.terminal)) { onOpenTerminal() }
            Item(text = stringResource(R.string.preview)) { onOpenPreview() }
            Item(text = stringResource(R.string.format_document)) { actions.formatDocument() }
            Item(text = stringResource(R.string.resolve_conflicts)) { onResolveConflicts() }
            Item(text = stringResource(R.string.problems)) { onOpenProblems() }
            Item(text = stringResource(R.string.split_view)) { actions.toggleSplit() }
        }
        Spacer(Modifier.width(8.dp))
        if (state.diagnostics.isNotEmpty()) {
            val errorColor = MaterialTheme.colorScheme.error
            val warnColor = Color(0xFFFFB300)
            val problemsCd = stringResource(R.string.problems_summary_cd, state.errorCount, state.warningCount)
            TextButton(
                onClick = onOpenProblems,
                modifier = Modifier.semantics { contentDescription = problemsCd },
            ) {
                Text(
                    text = "\u26A0 ${state.errorCount}/${state.warningCount}",
                    color = if (state.errorCount > 0) errorColor else warnColor,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        Text(
            text = tab.language.label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(start = 12.dp),
        )
        Text(
            text = "${tab.charsetName} \u00B7 ${tab.lineEndingName}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}

/** A banner shown when the open file changed on disk under unsaved edits: reload or keep. */
@Composable
internal fun DiskChangedBanner(
    onReload: () -> Unit,
    onKeep: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.secondaryContainer)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.disk_changed),
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onReload) { Text(stringResource(R.string.reload)) }
        TextButton(onClick = onKeep) { Text(stringResource(R.string.keep_mine)) }
    }
}

/** The command-palette registry: named actions mapped to editor callbacks and nav destinations. */
@Composable
internal fun editorCommands(
    actions: CodeActions,
    onToggleFind: () -> Unit,
    onGoToLine: () -> Unit,
    onQuickOpen: () -> Unit,
    onOutline: () -> Unit,
    onResolveConflicts: () -> Unit,
    onProblems: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenGit: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenPreview: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenFolder: () -> Unit,
    onOpenFile: () -> Unit,
): List<PickerItem> =
    listOf(
        PickerItem(stringResource(R.string.quick_open)) { onQuickOpen() },
        PickerItem(stringResource(UiR.string.save)) { actions.save() },
        PickerItem(stringResource(R.string.save_all)) { actions.saveAll() },
        PickerItem(stringResource(R.string.find)) { onToggleFind() },
        PickerItem(stringResource(R.string.go_to_line)) { onGoToLine() },
        PickerItem(stringResource(R.string.go_to_symbol)) { onOutline() },
        PickerItem(stringResource(R.string.toggle_comment)) { actions.toggleComment() },
        PickerItem(stringResource(R.string.duplicate_line)) { actions.duplicateLine() },
        PickerItem(stringResource(R.string.move_line_up)) { actions.moveLineUp() },
        PickerItem(stringResource(R.string.move_line_down)) { actions.moveLineDown() },
        PickerItem(stringResource(R.string.delete_line)) { actions.deleteLine() },
        PickerItem(stringResource(R.string.format_document)) { actions.formatDocument() },
        PickerItem(stringResource(R.string.resolve_conflicts)) { onResolveConflicts() },
        PickerItem(stringResource(R.string.problems)) { onProblems() },
        PickerItem(stringResource(R.string.split_view)) { actions.toggleSplit() },
        PickerItem(stringResource(R.string.soft_wrap)) { actions.toggleSoftWrap() },
        PickerItem(stringResource(UiR.string.undo)) { actions.undo() },
        PickerItem(stringResource(R.string.redo)) { actions.redo() },
        PickerItem(stringResource(R.string.search_in_project)) { onOpenSearch() },
        PickerItem(stringResource(R.string.source_control)) { onOpenGit() },
        PickerItem(stringResource(R.string.terminal)) { onOpenTerminal() },
        PickerItem(stringResource(R.string.preview)) { onOpenPreview() },
        PickerItem(stringResource(UiR.string.settings)) { onOpenSettings() },
        PickerItem(stringResource(R.string.open_folder)) { onOpenFolder() },
        PickerItem(stringResource(R.string.open_file)) { onOpenFile() },
    )
