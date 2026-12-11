package com.vayunmathur.code.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.code.Route
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.util.NavBackStack

/** Every value the settings screen draws, so previews can supply literals. */
data class SettingsValues(
    val themeMode: String,
    val editorTheme: String,
    val fontSize: Int,
    val tabWidth: Int,
    val autoIndent: Boolean,
    val autoCloseBrackets: Boolean,
    val softWrap: Boolean,
    val autoSave: Boolean,
    val trimTrailingOnSave: Boolean,
    val finalNewlineOnSave: Boolean,
    val experimentalEditor: Boolean,
    val showWhitespace: Boolean,
    val showIndentGuides: Boolean,
    val showMinimap: Boolean,
    val snippetsCount: Int,
)

/** The settings screen's callbacks, grouped so the content stays stateless. */
class SettingsActions(
    val onOpenTheme: () -> Unit,
    val onOpenEditorTheme: () -> Unit,
    val onOpenTabWidth: () -> Unit,
    val onFontSize: (Int) -> Unit,
    val onAutoIndent: (Boolean) -> Unit,
    val onAutoCloseBrackets: (Boolean) -> Unit,
    val onSoftWrap: () -> Unit,
    val onAutoSave: (Boolean) -> Unit,
    val onTrimTrailing: (Boolean) -> Unit,
    val onFinalNewline: (Boolean) -> Unit,
    val onExperimental: (Boolean) -> Unit,
    val onShowWhitespace: (Boolean) -> Unit,
    val onShowIndentGuides: (Boolean) -> Unit,
    val onShowMinimap: (Boolean) -> Unit,
    val onOpenSnippets: () -> Unit,
    val onReset: () -> Unit,
)

/**
 * Editor preferences: appearance (theme) and editor behaviour (font size, tab width, the
 * smart-input toggles and soft-wrap default). Each control writes straight through the
 * ViewModel, which persists it and updates the observable state the editor reads.
 * The three single-choice dialogs are routes, pushed from the rows.
 */
@Composable
fun SettingsPage(viewModel: EditorViewModel, backStack: NavBackStack<Route>) {
    AppScaffold(title = stringResource(UiR.string.settings), backStack = backStack) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            SettingsContent(
                values = SettingsValues(
                    themeMode = viewModel.themeMode,
                    editorTheme = viewModel.editorTheme,
                    fontSize = viewModel.fontSize,
                    tabWidth = viewModel.tabWidth,
                    autoIndent = viewModel.autoIndent,
                    autoCloseBrackets = viewModel.autoCloseBrackets,
                    softWrap = viewModel.softWrap,
                    autoSave = viewModel.autoSave,
                    trimTrailingOnSave = viewModel.trimTrailingOnSave,
                    finalNewlineOnSave = viewModel.finalNewlineOnSave,
                    experimentalEditor = viewModel.experimentalEditor,
                    showWhitespace = viewModel.showWhitespace,
                    showIndentGuides = viewModel.showIndentGuides,
                    showMinimap = viewModel.showMinimap,
                    snippetsCount = viewModel.userSnippets.size,
                ),
                actions = SettingsActions(
                    onOpenTheme = { backStack.add(Route.ThemeChoiceDialog) },
                    onOpenEditorTheme = { backStack.add(Route.EditorThemeChoiceDialog) },
                    onOpenTabWidth = { backStack.add(Route.TabWidthChoiceDialog) },
                    onFontSize = { viewModel.actions.setFontSize(it) },
                    onAutoIndent = viewModel.actions::setAutoIndent,
                    onAutoCloseBrackets = viewModel.actions::setAutoCloseBrackets,
                    onSoftWrap = { viewModel.actions.toggleSoftWrap() },
                    onAutoSave = viewModel::setAutoSave,
                    onTrimTrailing = viewModel::setTrimTrailingOnSave,
                    onFinalNewline = viewModel::setFinalNewlineOnSave,
                    onExperimental = viewModel::setExperimentalEditor,
                    onShowWhitespace = viewModel::setShowWhitespace,
                    onShowIndentGuides = viewModel::setShowIndentGuides,
                    onShowMinimap = viewModel::setShowMinimap,
                    onOpenSnippets = { backStack.add(Route.Snippets) },
                    onReset = viewModel::resetAllSettings,
                ),
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
